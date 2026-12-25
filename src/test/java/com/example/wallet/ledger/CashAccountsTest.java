package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.IntStream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.money.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/** Which cash account a payment uses is random, so these tests repeat what could go well by luck. */
@IntegrationTest
class CashAccountsTest {

	private static final int OFTEN = 20;

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void theCodeAndTheDatabaseKnowTheSameAccounts() {
		assertThat(this.jdbc.sql("SELECT id FROM accounts WHERE type = 'SYSTEM'").query(UUID.class).list())
			.containsExactlyInAnyOrderElementsOf(CashAccounts.ALL);
	}

	@Test
	void aRetryIsRecognizedWhicheverAccountItPicks() {
		UUID agent = UUID.randomUUID();
		UUID ana = UUID.randomUUID();
		Consent consent = new Consent(UUID.randomUUID(), Instant.now());

		assertThat(IntStream.range(0, OFTEN)
			.mapToObj((i) -> Posting.cashIn(agent, "key", ana, new Money(1_000)).fingerprint()))
			.containsOnly("CASH_IN:00000000-0000-0000-0000-000000000001:" + ana + ":1000");
		assertThat(IntStream.range(0, OFTEN)
			.mapToObj((i) -> Posting.cashOut(agent, "key", UUID.randomUUID(), ana, new Money(1_000), consent)
				.fingerprint()))
			.containsOnly("CASH_OUT:" + ana + ":00000000-0000-0000-0000-000000000001:1000:" + consent.id());
	}

	@Test
	void aCashInFromBeforeTheSplitCanBeRetriedAndReversed() {
		UUID ana = this.wallet.openAccount("Split Ana");
		String key = newKey();
		UUID old = insertCashInFromBeforeTheSplit(key, ana);

		MvcTestResult retry = this.wallet.cashIn(key, ana, "10.00");
		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(old.toString());
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("10.00");

		MvcTestResult reversal = this.wallet.reverseCashIn(newKey(), old);
		assertThat(reversal).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("0.00");
		assertThat(leftAfter(old, transactionId(reversal))).isZero();
	}

	@Test
	void aReversalGoesBackToTheAccountOfItsCashIn() {
		UUID ana = this.wallet.openAccount("Split Ana");
		for (int i = 0; i < OFTEN; i++) {
			UUID cashIn = transactionId(this.wallet.cashIn(newKey(), ana, "10.00"));
			UUID reversal = transactionId(this.wallet.reverseCashIn(newKey(), cashIn));

			assertThat(leftAfter(cashIn, reversal)).isZero();
		}
	}

	/** How many accounts are not back where they were before these two transactions. */
	private long leftAfter(UUID cashIn, UUID reversal) {
		return this.jdbc.sql("""
				SELECT count(*) FROM (SELECT account_id FROM ledger_entries WHERE transaction_id IN (?, ?)
				                      GROUP BY account_id HAVING sum(amount) <> 0) AS changed
				""").params(cashIn, reversal).query(Long.class).single();
	}

	private static UUID transactionId(MvcTestResult result) {
		return UUID.fromString(read(result, "$.transactionId"));
	}

	/** Exactly what version 11 of the database got from the application. */
	private UUID insertCashInFromBeforeTheSplit(String key, UUID accountId) {
		UUID id = UUID.randomUUID();
		UUID agent = this.wallet.agentId();
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint)
					VALUES (?, 'CASH_IN', 1000, ?, ?, ?)
					""")
				.params(id, agent, key,
						"CASH_IN:00000000-0000-0000-0000-000000000001:" + accountId + ":1000")
				.update();
			this.jdbc.sql("""
					WITH changed AS (
					    UPDATE accounts SET balance = balance + CASE WHEN type = 'SYSTEM' THEN -1000 ELSE 1000 END
					    WHERE id IN ('00000000-0000-0000-0000-000000000001', ?) RETURNING id, type, balance)
					INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
					SELECT ?, id, CASE WHEN type = 'SYSTEM' THEN -1000 ELSE 1000 END, balance FROM changed
					""").params(accountId, id).update();
		});
		return id;
	}

}
