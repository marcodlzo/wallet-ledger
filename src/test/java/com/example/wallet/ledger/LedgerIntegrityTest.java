package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Goes around the application and writes SQL directly, to prove that PostgreSQL itself
 * protects the ledger even if application code has a bug.
 */
@IntegrationTest
class LedgerIntegrityTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	UUID ana;

	@BeforeEach
	void setUp() {
		this.ana = this.wallet.openAccountWith("Ana", "100.00");
		this.wallet.transfer(newKey(), this.ana, this.wallet.openAccount("Ben"), "25.00");
	}

	@Test
	void entriesCannotBeChanged() {
		assertThatThrownBy(() -> this.jdbc.sql("UPDATE ledger_entries SET amount = 1 WHERE account_id = ?")
			.param(this.ana)
			.update()).hasMessageContaining("append-only");
	}

	@Test
	void entriesCannotBeDeleted() {
		assertThatThrownBy(() -> this.jdbc.sql("DELETE FROM ledger_entries WHERE account_id = ?")
			.param(this.ana)
			.update()).hasMessageContaining("append-only");
	}

	@Test
	void transactionsCannotBeChanged() {
		assertThatThrownBy(() -> this.jdbc.sql("UPDATE ledger_transactions SET amount = 1 WHERE requested_by = ?")
			.param(this.wallet.userId("Ana"))
			.update()).hasMessageContaining("append-only");
	}

	@Test
	void transactionsCannotBeDeleted() {
		assertThatThrownBy(() -> this.jdbc.sql("DELETE FROM ledger_transactions WHERE requested_by = ?")
			.param(this.wallet.userId("Ana"))
			.update()).hasMessageContaining("append-only");
	}

	@Test
	void aTransactionMustSumToZero() {
		UUID transactionId = UUID.randomUUID();

		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
			insertTransaction(transactionId);
			insertEntry(transactionId);
		})).hasStackTraceContaining("does not balance");
	}

	@Test
	void aTransactionMustHaveEntries() {
		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> insertTransaction(UUID.randomUUID())))
			.hasStackTraceContaining("does not balance: 0 entries");
	}

	@Test
	void aFinishedTransactionGetsNoMoreEntries() {
		UUID finished = UUID.fromString(read(this.wallet.cashIn(newKey(), this.ana, "10.00"), "$.transactionId"));

		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> insertEntry(finished)))
			.hasStackTraceContaining("does not balance: 3 entries");
	}

	@Test
	void aUserBalanceCannotGoNegative() {
		assertThatThrownBy(
				() -> this.jdbc.sql("UPDATE accounts SET balance = -1 WHERE id = ?").param(this.ana).update())
			.hasMessageContaining("user_balance_not_negative");
	}

	@Test
	void storedBalancesMatchTheLedger() {
		Long mismatches = this.jdbc.sql("""
				SELECT count(*) FROM accounts a
				WHERE a.balance <> (SELECT coalesce(sum(e.amount), 0) FROM ledger_entries e WHERE e.account_id = a.id)
				""").query(Long.class).single();

		assertThat(mismatches).isZero();
	}

	private void insertTransaction(UUID id) {
		this.jdbc.sql("""
				INSERT INTO ledger_transactions (id, type, amount, requested_by, idempotency_key, request_fingerprint)
				VALUES (?, 'CASH_IN', 500, ?, ?, 'test')""")
			.param(id)
			.param(this.wallet.userId("Ana"))
			.param(newKey())
			.update();
	}

	private void insertEntry(UUID transactionId) {
		this.jdbc.sql("""
				INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
				VALUES (?, ?, 500, 8000)""").param(transactionId).param(this.ana).update();
	}

}
