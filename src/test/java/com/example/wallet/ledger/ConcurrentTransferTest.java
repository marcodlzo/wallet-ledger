package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@Timeout(60)
class ConcurrentTransferTest {

	private static final Money TEN_PESOS = new Money(1_000);

	@Autowired
	LedgerService ledger;

	@Autowired
	WalletApi wallet;

	@Autowired
	TransactionTemplate transaction;

	@Test
	void neverSpendsTheSameMoneyTwice() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		List<Object> outcomes = runTogether(20,
				(i) -> this.ledger.transfer(this.wallet.userId("Ana"), newKey(), ana, ben, TEN_PESOS, null));

		assertThat(outcomes).filteredOn(Receipt.class::isInstance).hasSize(10);
		assertThat(outcomes).filteredOn(InsufficientFundsException.class::isInstance).hasSize(10);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("0.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("100.00");
	}

	@Test
	void transfersInOppositeDirectionsDoNotDeadlock() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "1000.00");
		UUID ben = this.wallet.openAccountWith("Ben", "1000.00");

		List<Object> outcomes = runTogether(40,
				(i) -> (i % 2 == 0) ? this.ledger.transfer(this.wallet.userId("Ana"), newKey(), ana, ben, TEN_PESOS, null)
						: this.ledger.transfer(this.wallet.userId("Ben"), newKey(), ben, ana, TEN_PESOS, null));

		assertThat(outcomes).hasSize(40).allMatch(Receipt.class::isInstance);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("1000.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
	}

	/** No two transfers share an account, so only the lock on the user makes them queue. */
	@Test
	void manyAccountsTogetherCannotPassTheDailyLimit() throws Exception {
		List<UUID> accounts = new ArrayList<>();
		List<UUID> friends = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			accounts.add(this.wallet.openAccountWith("Many Accounts", "20000.00"));
			friends.add(this.wallet.openAccount("Friend"));
		}
		UUID sender = this.wallet.userId("Many Accounts");
		Money twentyThousand = new Money(2_000_000);

		List<Object> outcomes = runTogether(10, (i) -> this.ledger.transfer(sender, newKey(), accounts.get(i),
				friends.get(i), twentyThousand, null));

		assertThat(outcomes).filteredOn(Receipt.class::isInstance).hasSize(2);
		assertThat(outcomes).filteredOn(DailyLimitExceededException.class::isInstance).hasSize(8);
	}

	@Test
	void simultaneousRetriesWithOneKeyMoveMoneyOnce() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();

		List<Object> outcomes = runTogether(10,
				(i) -> this.ledger.transfer(this.wallet.userId("Ana"), key, ana, ben, TEN_PESOS, null));

		assertThat(outcomes).hasSize(10).allMatch(Receipt.class::isInstance);
		assertThat(outcomes).extracting((outcome) -> ((Receipt) outcome).transactionId()).containsOnly(
				((Receipt) outcomes.getFirst()).transactionId());
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("90.00");
	}

	@Test
	void simultaneousReversalsTakeTheMoneyBackOnce() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID cashIn = UUID.fromString(read(this.wallet.cashIn(newKey(), ana, "10.00"), "$.transactionId"));
		UUID agent = this.wallet.agentId();

		List<Object> outcomes = runTogether(10, (i) -> this.ledger.reverseCashIn(agent, newKey(), cashIn));

		assertThat(outcomes).filteredOn(Receipt.class::isInstance).hasSize(1);
		assertThat(outcomes).filteredOn(AlreadyReversedException.class::isInstance).hasSize(9);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	/** Both change an internal account too. With only one of those, the second would wait for the first. */
	@Test
	void aCashInDoesNotWaitForTheCashInOfSomeoneElse() throws Exception {
		UUID agent = this.wallet.agentId();
		UUID ana = this.wallet.openAccount("Ana");
		List<UUID> others = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			others.add(this.wallet.openAccount("Ben"));
		}

		try (ExecutorService executor = Executors.newFixedThreadPool(others.size())) {
			this.transaction.executeWithoutResult((status) -> {
				this.ledger.cashIn(agent, newKey(), ana, TEN_PESOS);
				// Not committed yet, so all its locks are held. One in eight of the others picks the same account.
				CompletableFuture<?>[] cashIns = others.stream()
					.map((account) -> CompletableFuture
						.runAsync(() -> this.ledger.cashIn(agent, newKey(), account, TEN_PESOS), executor))
					.toArray(CompletableFuture[]::new);
				assertThat(CompletableFuture.anyOf(cashIns)).succeedsWithin(Duration.ofSeconds(10));
			});
		}

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("10.00");
		assertThat(others).allSatisfy((account) -> assertThat(this.wallet.balanceOf(account)).isEqualTo("10.00"));
	}

	@Test
	void everyKindOfPaymentAtOnceDoesNotDeadlock() throws Exception {
		UUID ana = this.wallet.openAccountWith("Ana", "1000.00");
		UUID ben = this.wallet.openAccountWith("Ben", "1000.00");
		UUID agent = this.wallet.agentId();
		List<UUID> wrong = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			wrong.add(this.ledger.cashIn(agent, newKey(), ana, TEN_PESOS).transactionId());
		}

		List<Object> outcomes = runTogether(50, (i) -> switch (i % 5) {
			case 0 -> this.ledger.cashIn(agent, newKey(), ben, TEN_PESOS);
			case 1 -> this.ledger.cashOut(agent, newKey(), this.wallet.userId("Ana"), ana, TEN_PESOS,
					new Consent(UUID.randomUUID(), Instant.now()), () -> {
					});
			case 2 -> this.ledger.transfer(this.wallet.userId("Ana"), newKey(), ana, ben, TEN_PESOS, null);
			case 3 -> this.ledger.transfer(this.wallet.userId("Ben"), newKey(), ben, ana, TEN_PESOS, null);
			default -> this.ledger.reverseCashIn(agent, newKey(), wrong.get(i / 5));
		});

		assertThat(outcomes).hasSize(50).allMatch(Receipt.class::isInstance);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("900.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1100.00");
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
