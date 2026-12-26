package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class StatementApiTest {

	private static final String HEADER = "Date,Time,Details,Note,Amount,Balance,Reference";

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	private final YearMonth thisMonth = YearMonth.now(ZoneId.of("Asia/Manila"));

	@Test
	void listsTheEntriesOfTheMonthOldestFirst() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "1500.00");
		UUID ben = this.wallet.openAccount("Statement Ben");
		this.wallet.transferWithNote(newKey(), ana, ben, "120.75", "Lunch, and coffee ☕");

		MvcTestResult statement = statementOf("Statement Ana", ana, this.thisMonth.toString());

		assertThat(statement).hasStatusOk()
			.hasHeader("Content-Type", "text/csv;charset=UTF-8")
			.hasHeader("Content-Disposition",
					"attachment; filename=\"wallet-statement-%s.csv\"".formatted(this.thisMonth));
		List<String> lines = body(statement).lines().toList();
		assertThat(lines).hasSize(3);
		// Excel needs the byte order mark to read the file as UTF-8.
		assertThat(lines.get(0)).isEqualTo("\uFEFF" + HEADER);
		assertThat(lines.get(1)).matches("\\d{4}-\\d{2}-\\d{2},\\d{2}:\\d{2}:\\d{2},Cash in,,1500.00,1500.00,[0-9a-f-]{36}");
		assertThat(lines.get(2)).contains(",Sent to St••• B.,\"Lunch, and coffee ☕\",-120.75,1379.25,");
		assertThat(body(statementOf("Statement Ben", ben, this.thisMonth.toString())))
			.contains(",From St••• A.,\"Lunch, and coffee ☕\",120.75,120.75,");
	}

	@Test
	void describesWhatHappenedAtTheCounter() {
		UUID ana = this.wallet.openAccountWith("Statement Counter", "100.00");
		String wrong = read(this.wallet.cashIn(newKey(), ana, "50.00"), "$.transactionId");
		this.wallet.reverseCashIn(newKey(), UUID.fromString(wrong));
		String code = read(this.wallet.cashOutCodeAs("Statement Counter", ana, "30.00"), "$.code");
		this.wallet.cashOut(newKey(), "Statement Counter", code);

		assertThat(body(statementOf("Statement Counter", ana, this.thisMonth.toString())))
			.contains(",Cash-in taken back,,-50.00,100.00,", ",Cash out,,-30.00,70.00,");
	}

	@Test
	void aNoteCannotRunAsAFormulaInASpreadsheet() {
		UUID sender = this.wallet.openAccountWith("Statement Sender", "100.00");
		UUID target = this.wallet.openAccount("Statement Target");
		this.wallet.transferWithNote(newKey(), sender, target, "1.00", "=1+1");

		assertThat(body(statementOf("Statement Target", target, this.thisMonth.toString()))).contains(",'=1+1,1.00,");
	}

	@Test
	void aMonthWithoutEntriesHasOnlyTheHeader() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		assertThat(body(statementOf("Statement Ana", ana, this.thisMonth.minusMonths(1).toString())))
			.isEqualTo("\uFEFF" + HEADER + "\r\n");
	}

	/** Java knows months that PostgreSQL can't store. */
	@ParameterizedTest
	@ValueSource(strings = { "9999-12", "+10000-01", "+999999999-12", "0000-01", "-0001-12", "-999999999-01" })
	void aMonthFarAwayHasOnlyTheHeader(String month) {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		MvcTestResult statement = statementOf("Statement Ana", ana, month);

		assertThat(statement).hasStatusOk();
		assertThat(body(statement)).isEqualTo("\uFEFF" + HEADER + "\r\n");
	}

	@Test
	void aMonthStartsAtMidnightInManila() {
		UUID ana = this.wallet.openAccount("Statement Ana");
		UUID last = insertCashInAt("2026-02-28T23:59:59+08:00", ana, 1000);
		UUID first = insertCashInAt("2026-03-01T00:00:00+08:00", ana, 2000);

		assertThat(body(statementOf("Statement Ana", ana, "2026-02"))).isEqualTo(
				"\uFEFF" + HEADER + "\r\n2026-02-28,23:59:59,Cash in,,10.00,10.00," + last + "\r\n");
		assertThat(body(statementOf("Statement Ana", ana, "2026-03"))).isEqualTo(
				"\uFEFF" + HEADER + "\r\n2026-03-01,00:00:00,Cash in,,20.00,30.00," + first + "\r\n");
	}

	/** A payment gets its time before it waits for the account, so a later one can overtake it. */
	@Test
	void aPaymentThatWaitedOverMidnightIsInTheMonthOfItsTime() {
		UUID ana = this.wallet.openAccount("Statement Ana");
		insertCashInAt("2026-02-28T23:59:58+08:00", ana, 100);
		UUID overtaking = insertCashInAt("2026-03-01T00:00:00+08:00", ana, 200);
		UUID waiting = insertCashInAt("2026-02-28T23:59:59+08:00", ana, 400);
		insertCashInAt("2026-03-01T00:00:01+08:00", ana, 800);

		assertThat(body(statementOf("Statement Ana", ana, "2026-02"))).contains(waiting.toString())
			.doesNotContain(overtaking.toString())
			.hasLineCount(3);
		assertThat(body(statementOf("Statement Ana", ana, "2026-03"))).contains(overtaking.toString())
			.doesNotContain(waiting.toString())
			.hasLineCount(3);
	}

	@Test
	void theStatementOfAnotherUserLooksMissing() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		assertThat(statementOf("Statement Ben", ana, this.thisMonth.toString())).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void rejectsAMonthThatDoesNotExist() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		assertThat(statementOf("Statement Ana", ana, "2026-13")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	private MvcTestResult statementOf(String person, UUID accountId, String month) {
		return this.wallet.getAs(person, "/api/accounts/%s/statement?month=%s".formatted(accountId, month));
	}

	/** Ledger rows can't be changed afterwards, so an old one has to be inserted as old. */
	private UUID insertCashInAt(String time, UUID accountId, long amount) {
		UUID id = UUID.randomUUID();
		// Before the transaction, because it may log the agent in, and the login limit refuses to run inside one.
		UUID agent = this.wallet.agentId();
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint, created_at)
					VALUES (?, 'CASH_IN', ?, ?, ?, 'test', ?)
					""").params(id, amount, agent, newKey(), OffsetDateTime.parse(time)).update();
			insertEntry(id, LedgerService.CASH_ACCOUNT, -amount);
			insertEntry(id, accountId, amount);
		});
		return id;
	}

	private void insertEntry(UUID transactionId, UUID accountId, long amount) {
		long balance = this.jdbc.sql("UPDATE accounts SET balance = balance + ? WHERE id = ? RETURNING balance")
			.params(amount, accountId)
			.query(Long.class)
			.single();
		this.jdbc.sql("""
				INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after) VALUES (?, ?, ?, ?)
				""").params(transactionId, accountId, amount, balance).update();
	}

}
