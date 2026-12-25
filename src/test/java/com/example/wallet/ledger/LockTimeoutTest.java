package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.example.wallet.DatabaseLocks;
import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.flywaydb.core.Flyway;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/** Without a limit, requests that wait for a stuck lock would use up all database connections. */
@IntegrationTest
@Timeout(60)
class LockTimeoutTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	Flyway flyway;

	/** The web page takes a 5xx for an unknown result, and retries with the same key. */
	@Test
	void aPaymentGivesUpOnAStuckLockAndCanBeRetriedWithTheSameKey() {
		UUID ana = this.wallet.openAccount("Stuck Ana");
		String key = newKey();
		this.wallet.agentId(); // Logs the agent in, so that only the cash-in is timed.

		this.transaction.executeWithoutResult((status) -> {
			this.jdbc.sql("SELECT 1 FROM accounts WHERE id = ? FOR UPDATE").param(ana).query().singleValue();
			CompletableFuture<MvcTestResult> cashIn = CompletableFuture
				.supplyAsync(() -> this.wallet.cashIn(key, ana, "10.00"));
			DatabaseLocks.waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);

			assertThat(cashIn).succeedsWithin(Duration.ofSeconds(10))
				.satisfies((result) -> assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE));
		});
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("0.00");

		assertThat(this.wallet.cashIn(key, ana, "10.00")).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("10.00");
	}

	/** The nightly check and migrations read or change whole tables, so statements have no limit. */
	@Test
	void onlyWaitingIsLimited() {
		assertThat(setting("lock_timeout")).isEqualTo("5s");
		assertThat(setting("idle_in_transaction_session_timeout")).isEqualTo("1min");
		assertThat(setting("statement_timeout")).isEqualTo("0");
	}

	/**
	 * By default, Flyway keeps its lock in a transaction that is idle while a migration runs.
	 * PostgreSQL would end it after a minute, and the application would not start.
	 */
	@Test
	void aLongMigrationDoesNotLoseTheLockOfFlyway() {
		assertThat(this.flyway.getConfiguration()
			.getConfigurationExtension(PostgreSQLConfigurationExtension.class)
			.isTransactionalLock()).isFalse();
	}

	private String setting(String name) {
		return this.jdbc.sql("SELECT current_setting(?)").param(name).query(String.class).single();
	}

}
