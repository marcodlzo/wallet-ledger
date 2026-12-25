package com.example.wallet.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class AccountApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	AccountService accounts;

	@Autowired
	JdbcClient jdbc;

	@Test
	void opensAnAccountWithZeroBalance() {
		UUID account = this.wallet.openAccount("Ana");

		assertThat(this.wallet.balanceOf(account)).isEqualTo("0.00");
	}

	@Test
	void listsOnlyTheAccountsOfTheCaller() {
		UUID first = this.wallet.openAccount("Carla");
		UUID second = this.wallet.openAccount("Carla");
		this.wallet.openAccount("Ana");

		assertThat(this.wallet.getAs("Carla", "/api/accounts")).hasStatusOk()
			.bodyJson()
			.extractingPath("$[*].id")
			.asArray()
			.containsExactly(first.toString(), second.toString());
	}

	@Test
	void returnsNotFoundForAnUnknownAccount() {
		assertThat(this.wallet.getAs("Ana", "/api/accounts/" + UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void hidesAccountsOfOtherUsers() {
		UUID ana = this.wallet.openAccount("Ana");

		assertThat(this.wallet.getAs("Ben", "/api/accounts/" + ana)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.getAs("Ben", "/api/accounts/" + ana + "/entries")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void refusesMoreThanAHundredAccounts() {
		openMany("Account Collector", 100);

		assertThat(this.wallet.postWithToken(this.wallet.tokenOf("Account Collector"), "/api/accounts", ""))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.bodyJson()
			.extractingPath("$.title")
			.isEqualTo("Too many accounts");
		assertThat(numberOfAccountsOf("Account Collector")).isEqualTo(100);
	}

	/** Without a lock on the user, all of them would count 99 accounts. */
	@Test
	void openingManyAccountsAtOnceCannotPassTheLimit() throws Exception {
		openMany("Account Racer", 99);
		UUID owner = this.wallet.userId("Account Racer");

		CountDownLatch start = new CountDownLatch(1);
		Callable<Account> open = () -> {
			start.await();
			return this.accounts.open(owner);
		};
		try (ExecutorService executor = Executors.newFixedThreadPool(20)) {
			List<Future<Account>> outcomes = IntStream.range(0, 20).mapToObj((i) -> executor.submit(open)).toList();
			start.countDown();

			int opened = 0;
			for (Future<Account> outcome : outcomes) {
				try {
					outcome.get();
					opened++;
				}
				catch (ExecutionException ex) {
					assertThat(ex.getCause()).isInstanceOf(TooManyAccountsException.class);
				}
			}
			assertThat(opened).isEqualTo(1);
		}
		assertThat(numberOfAccountsOf("Account Racer")).isEqualTo(100);
	}

	private void openMany(String owner, int accounts) {
		this.jdbc.sql("""
				INSERT INTO accounts (id, type, owner_id) SELECT gen_random_uuid(), 'USER', ? FROM generate_series(1, ?)
				""").params(this.wallet.userId(owner), accounts).update();
	}

	private int numberOfAccountsOf(String owner) {
		return JsonPath.<List<Object>>read(WalletApi.body(this.wallet.getAs(owner, "/api/accounts")), "$").size();
	}

}
