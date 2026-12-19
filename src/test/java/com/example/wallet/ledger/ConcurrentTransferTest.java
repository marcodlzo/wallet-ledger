package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@IntegrationTest
@Timeout(60)
class ConcurrentTransferTest {

	private static final Money TEN_PESOS = new Money(1_000);

	@Autowired
	MockMvcTester mvc;

	@Autowired
	LedgerService ledger;

	WalletApi wallet;

	@BeforeEach
	void setUp() {
		this.wallet = new WalletApi(this.mvc);
	}

	@Test
	void neverSpendsTheSameMoneyTwice() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		List<Object> outcomes = runTogether(20, (i) -> this.ledger.transfer(newKey(), ana, ben, TEN_PESOS));

		assertThat(outcomes).filteredOn(Receipt.class::isInstance).hasSize(10);
		assertThat(outcomes).filteredOn(InsufficientFundsException.class::isInstance).hasSize(10);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("0.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("100.00");
	}

	@Test
	void transfersInOppositeDirectionsDoNotDeadlock() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "1000.00");
		UUID ben = this.wallet.openAccountWith("Ben", "1000.00");

		List<Object> outcomes = runTogether(40, (i) -> (i % 2 == 0) ? this.ledger.transfer(newKey(), ana, ben, TEN_PESOS)
				: this.ledger.transfer(newKey(), ben, ana, TEN_PESOS));

		assertThat(outcomes).hasSize(40).allMatch(Receipt.class::isInstance);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("1000.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
	}

	@Test
	void simultaneousRetriesWithOneKeyMoveMoneyOnce() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();

		List<Object> outcomes = runTogether(10, (i) -> this.ledger.transfer(key, ana, ben, TEN_PESOS));

		assertThat(outcomes).hasSize(10).allMatch(Receipt.class::isInstance);
		assertThat(outcomes).extracting((outcome) -> ((Receipt) outcome).transactionId()).containsOnly(
				((Receipt) outcomes.getFirst()).transactionId());
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("90.00");
	}

	/** Runs all tasks at once and returns each result, or the exception it threw. */
	private static List<Object> runTogether(int tasks, IndexedTask task) throws InterruptedException {
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newFixedThreadPool(tasks)) {
			List<Future<Object>> futures = new ArrayList<>();
			for (int i = 0; i < tasks; i++) {
				int index = i;
				Callable<Object> callable = () -> {
					start.await();
					return task.run(index);
				};
				futures.add(executor.submit(callable));
			}
			start.countDown();
			List<Object> outcomes = new ArrayList<>();
			for (Future<Object> future : futures) {
				try {
					outcomes.add(future.get());
				}
				catch (ExecutionException ex) {
					outcomes.add(ex.getCause());
				}
			}
			return outcomes;
		}
	}

	private interface IndexedTask {

		Object run(int index) throws Exception;

	}

}
