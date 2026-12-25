package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class CashInApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	LedgerService ledger;

	@Autowired
	CounterController counter;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void customersCannotSeeOrReverseCashIns() {
		UUID cashIn = cashIn(this.wallet.openAccount("Counter Ana"), "10.00");

		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/entries")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(this.wallet.reverseCashInWithToken(this.wallet.tokenOf("Counter Ana"), newKey(), cashIn))
			.hasStatus(HttpStatus.FORBIDDEN);
	}

	@Test
	void reversingACashInTakesTheMoneyBack() {
		UUID ana = this.wallet.openAccountWith("Counter Ana", "100.00");
		UUID wrong = cashIn(ana, "5000.00");

		MvcTestResult reversal = this.wallet.reverseCashIn(newKey(), wrong);

		assertThat(reversal).hasStatus(HttpStatus.CREATED);
		assertThat(read(reversal, "$.type")).isEqualTo("REVERSAL");
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
		MvcTestResult entries = this.wallet.getAs("Counter Ana", "/api/accounts/" + ana + "/entries");
		assertThat(read(entries, "$.items[0].type")).isEqualTo("REVERSAL");
		assertThat(read(entries, "$.items[0].amount")).isEqualTo("-5000.00");
		assertThat(this.wallet.getAsAgent("/api/counter/entries")).bodyJson().extractingPath("$.items[0].reversed").isEqualTo(true);
	}

	@Test
	void aCashInCanBeReversedOnlyOnce() {
		UUID ana = this.wallet.openAccountWith("Counter Ana", "100.00");
		UUID wrong = cashIn(ana, "50.00");
		String key = newKey();
		MvcTestResult first = this.wallet.reverseCashIn(key, wrong);

		MvcTestResult retry = this.wallet.reverseCashIn(key, wrong);
		MvcTestResult again = this.wallet.reverseCashIn(newKey(), wrong);

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(read(first, "$.transactionId"));
		assertThat(again).hasStatus(HttpStatus.CONFLICT);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	@Test
	void oneKeyCannotReverseTwoCashIns() {
		UUID ana = this.wallet.openAccount("Counter Ana");
		UUID first = cashIn(ana, "50.00");
		UUID second = cashIn(ana, "50.00");
		String key = newKey();
		this.wallet.reverseCashIn(key, first);

		assertThat(this.wallet.reverseCashIn(key, second)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("50.00");
	}

	@Test
	void cannotTakeBackMoneyThatWasAlreadySpent() {
		UUID ana = this.wallet.openAccount("Counter Ana");
		UUID cashIn = cashIn(ana, "100.00");
		this.wallet.transfer(newKey(), ana, this.wallet.openAccount("Counter Ben"), "0.01");

		MvcTestResult reversal = this.wallet.reverseCashIn(newKey(), cashIn);

		assertThat(reversal).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(reversal, "$.title")).isEqualTo("Insufficient funds");
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("99.99");
	}

	@Test
	void cannotReverseACashInAfter15Minutes() {
		UUID ana = this.wallet.openAccount("Counter Ana");

		MvcTestResult reversal = this.wallet.reverseCashIn(newKey(), insertCashInFrom("16 minutes", ana, this.wallet.agentId()));

		assertThat(reversal).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(reversal, "$.title")).isEqualTo("Too late to reverse");
		assertThat(read(reversal, "$.detail")).isEqualTo("A cash-in can only be reversed in the first 15 minutes");
		assertThat(this.wallet.reverseCashIn(newKey(), insertCashInFrom("14 minutes", ana, this.wallet.agentId())))
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	void theCounterOffersToReverseACashInOnlyWhileThatWorks() {
		UUID ana = this.wallet.openAccount("Counter Ana");
		// Not the agent of the other tests, whose many newer entries would push these off the list.
		UUID agent = this.wallet.userId("Counter Old Agent");
		UUID late = insertCashInFrom("16 minutes", ana, agent);
		UUID inTime = insertCashInFrom("14 minutes", ana, agent);
		UUID reversed = insertCashInFrom("13 minutes", ana, agent);
		this.ledger.reverseCashIn(agent, newKey(), reversed);

		assertThat(this.counter.entries(agent, null).items()).extracting("transactionId", "reversible")
			.containsExactly(tuple(reversed, false), tuple(inTime, true), tuple(late, false));
	}

	@Test
	void onlyACashInByTheSameAgentCanBeReversed() {
		UUID ana = this.wallet.openAccountWith("Counter Ana", "100.00");
		UUID cashIn = cashIn(ana, "10.00");
		UUID transfer = UUID.fromString(
				read(this.wallet.transfer(newKey(), ana, this.wallet.openAccount("Counter Ben"), "5.00"),
						"$.transactionId"));

		assertThat(this.wallet.reverseCashIn(newKey(), transfer)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.reverseCashIn(newKey(), UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
		assertThatExceptionOfType(CashInNotFoundException.class)
			.isThrownBy(() -> this.ledger.reverseCashIn(this.wallet.userId("Counter Ben"), newKey(), cashIn));
		assertThatExceptionOfType(CashInNotFoundException.class)
			.isThrownBy(() -> this.ledger.reverseCashIn(this.wallet.userId("Counter Ana"), newKey(), transfer));
	}

	private UUID cashIn(UUID accountId, String amount) {
		return UUID.fromString(read(this.wallet.cashIn(newKey(), accountId, amount), "$.transactionId"));
	}

	/** Ledger rows can't be changed afterwards, so an old one has to be inserted as old. */
	private UUID insertCashInFrom(String age, UUID accountId, UUID agentId) {
		UUID id = UUID.randomUUID();
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint, created_at)
					VALUES (:id, 'CASH_IN', 1000, :agent, :key, 'test', now() - cast(:age AS interval))
					""")
				.param("id", id)
				.param("key", newKey())
				.param("age", age)
				.param("agent", agentId)
				.update();
			insertEntry(id, LedgerService.CASH_ACCOUNT, -1000);
			insertEntry(id, accountId, 1000);
		});
		return id;
	}

	private void insertEntry(UUID transactionId, UUID accountId, long amount) {
		long balance = this.jdbc.sql("UPDATE accounts SET balance = balance + ? WHERE id = ? RETURNING balance")
			.param(amount)
			.param(accountId)
			.query(Long.class)
			.single();
		this.jdbc.sql("""
				INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after) VALUES (?, ?, ?, ?)
				""").param(transactionId).param(accountId).param(amount).param(balance).update();
	}

}
