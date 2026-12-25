package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.ledger.CashDrawer.Totals;
import com.example.wallet.money.Money;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class CounterApiTest {

	private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

	private static final Totals NOTHING = new Totals(pesos("0"), pesos("0"), pesos("0"));

	@Autowired
	WalletApi wallet;

	@Autowired
	LedgerService ledger;

	@Autowired
	CashDrawer drawer;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void theAgentSeesTheirLatestCashInsAndCashOutsFirst() {
		UUID ana = this.wallet.openAccount("Counter Ana");
		this.wallet.cashIn(newKey(), ana, "100.00");
		MvcTestResult cashOut = cashOut("Counter Ana", ana, "30.00");

		MvcTestResult list = this.wallet.getAsAgent("/api/counter/entries");

		assertThat(list).hasStatusOk();
		assertThat(read(list, "$.items[0].transactionId")).isEqualTo(read(cashOut, "$.transactionId"));
		assertThat(read(list, "$.items[0].type")).isEqualTo("CASH_OUT");
		assertThat(read(list, "$.items[0].customer")).isEqualTo("Co••• A.");
		assertThat(read(list, "$.items[0].amount")).isEqualTo("30.00");
		assertThat(read(list, "$.items[1].type")).isEqualTo("CASH_IN");
		assertThat(read(list, "$.items[1].amount")).isEqualTo("100.00");
		assertThat(list).bodyJson().extractingPath("$.items[1].reversed").isEqualTo(false);
	}

	/** Half of the entries have the same time, so a page ends between two of them. */
	@Test
	void olderEntriesContinueWithoutGapsOrDuplicates() {
		UUID account = this.wallet.openAccount("Counter Ana");
		UUID agent = this.wallet.userId("Counter Paging Agent");
		String token = agentTokenOf("Counter Paging Agent");
		insertCashInsAtTheSameTime(70, account, agent);
		for (int i = 0; i < 40; i++) {
			this.ledger.cashIn(agent, newKey(), account, pesos("1.00"));
		}

		MvcTestResult first = entries(token, null);
		MvcTestResult second = entries(token, idsOf(first).getLast());
		MvcTestResult third = entries(token, idsOf(second).getLast());

		assertThat(idsOf(first)).hasSize(50);
		assertThat(first).bodyJson().extractingPath("$.hasNext").isEqualTo(true);
		assertThat(idsOf(second)).hasSize(50);
		assertThat(second).bodyJson().extractingPath("$.hasNext").isEqualTo(true);
		assertThat(idsOf(third)).hasSize(10);
		assertThat(third).bodyJson().extractingPath("$.hasNext").isEqualTo(false);
		assertThat(Stream.of(first, second, third).flatMap((page) -> idsOf(page).stream()))
			.containsExactlyElementsOf(allCashInsOf(agent));
	}

	@Test
	void theLastFullPageHasNoNext() {
		UUID agent = this.wallet.userId("Counter Fifty Agent");
		insertCashInsAtTheSameTime(50, this.wallet.openAccount("Counter Ana"), agent);

		MvcTestResult list = entries(agentTokenOf("Counter Fifty Agent"), null);

		assertThat(idsOf(list)).hasSize(50);
		assertThat(list).bodyJson().extractingPath("$.hasNext").isEqualTo(false);
	}

	@Test
	void theListOnlyContinuesAfterACashInOrCashOutOfTheAgent() {
		UUID account = this.wallet.openAccount("Counter Ana");
		UUID agent = this.wallet.userId("Counter Curious Agent");
		String token = agentTokenOf("Counter Curious Agent");
		Receipt own = this.ledger.cashIn(agent, newKey(), account, pesos("5.00"));
		Receipt wrong = this.ledger.cashIn(agent, newKey(), account, pesos("6.00"));
		Receipt reversal = this.ledger.reverseCashIn(agent, newKey(), wrong.transactionId());
		String ofOtherAgent = read(this.wallet.cashIn(newKey(), account, "7.00"), "$.transactionId");

		assertThat(idsOf(entries(token, null))).containsExactly(wrong.transactionId().toString(),
				own.transactionId().toString());
		assertThat(idsOf(entries(token, wrong.transactionId().toString())))
			.containsExactly(own.transactionId().toString());
		for (String unknown : List.of(ofOtherAgent, reversal.transactionId().toString(), newKey())) {
			MvcTestResult list = entries(token, unknown);
			assertThat(list).hasStatusOk();
			assertThat(idsOf(list)).isEmpty();
			assertThat(list).bodyJson().extractingPath("$.hasNext").isEqualTo(false);
		}
		assertThat(entries(token, "not-an-id")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void theDrawerAddsUpTheCashOfOneAgentOnOneDay() {
		UUID account = this.wallet.openAccount("Counter Ana");
		UUID ana = this.wallet.userId("Counter Ana");
		UUID agent = this.wallet.userId("Counter Drawer Agent");
		Receipt wrong = this.ledger.cashIn(agent, newKey(), account, pesos("500.00"));
		this.ledger.cashIn(agent, newKey(), account, pesos("100.00"));
		this.ledger.reverseCashIn(agent, newKey(), wrong.transactionId());
		this.ledger.cashOut(agent, newKey(), ana, account, pesos("30.50"),
				new Consent(UUID.randomUUID(), Instant.now()), () -> {
				});
		this.wallet.cashIn(newKey(), account, "7.00");

		LocalDate today = LocalDate.now(MANILA);
		assertThat(this.drawer.totalsOn(agent, today))
			.isEqualTo(new Totals(pesos("600.00"), pesos("530.50"), pesos("69.50")));
		assertThat(this.drawer.totalsOn(agent, today.plusDays(1))).isEqualTo(NOTHING);
		assertThat(this.drawer.totalsOn(agent, today.minusDays(1))).isEqualTo(NOTHING);
	}

	@Test
	void theAgentSeesTheirDrawer() {
		this.wallet.openAccountWith("Counter Ana", "100.00");

		MvcTestResult today = this.wallet.getAsAgent("/api/counter/today");

		assertThat(today).hasStatusOk();
		assertThat(new BigDecimal(read(today, "$.received"))).isGreaterThanOrEqualTo(new BigDecimal("100.00"));
		assertThat(new BigDecimal(read(today, "$.change")))
			.isEqualTo(new BigDecimal(read(today, "$.received")).subtract(new BigDecimal(read(today, "$.paidOut"))));
	}

	@Test
	void theAgentSeesTheirDrawerOfAnEarlierDay() {
		UUID account = this.wallet.openAccount("Counter Ana");
		UUID agent = this.wallet.userId("Counter Monday Agent");
		String token = agentTokenOf("Counter Monday Agent");
		insertCashIn("48 hours", account, agent);
		this.ledger.cashIn(agent, newKey(), account, pesos("3.00"));
		LocalDate today = LocalDate.now(MANILA);

		assertThat(totals(token, today.minusDays(2))).isEqualTo("10.00 - 0.00 = 10.00");
		assertThat(totals(token, today.minusDays(1))).isEqualTo("0.00 - 0.00 = 0.00");
		assertThat(totals(token, today)).isEqualTo("3.00 - 0.00 = 3.00");
		assertThat(body(day(token, today.toString())))
			.isEqualTo(body(this.wallet.getWithToken(token, "/api/counter/today")));
	}

	@Test
	void aCashInTakenBackLaterCountsOnTheDayItWasTakenBack() {
		UUID agent = this.wallet.userId("Counter Late Agent");
		String token = agentTokenOf("Counter Late Agent");
		UUID account = this.wallet.openAccount("Counter Ana");
		UUID wrong = insertCashIn("24 hours", account, agent);

		insertReversal(wrong, account, agent);

		LocalDate today = LocalDate.now(MANILA);
		assertThat(totals(token, today.minusDays(1))).isEqualTo("10.00 - 0.00 = 10.00");
		assertThat(totals(token, today)).isEqualTo("0.00 - 10.00 = -10.00");
	}

	@Test
	void theDrawerOfAnotherAgentIsNotIncluded() {
		this.wallet.openAccountWith("Counter Ana", "100.00");

		assertThat(totals(agentTokenOf("Counter Idle Agent"), LocalDate.now(MANILA))).isEqualTo("0.00 - 0.00 = 0.00");
	}

	/** Java knows days that PostgreSQL can't store. */
	@ParameterizedTest
	@ValueSource(strings = { "2999-01-01", "9999-12-31", "+999999999-12-31", "0000-01-01", "-9999-01-01" })
	void aDayWithoutEntriesHasZeros(String date) {
		MvcTestResult day = day(agentTokenOf("Counter Idle Agent"), date);

		assertThat(day).hasStatusOk();
		assertThat(read(day, "$.received")).isEqualTo("0.00");
		assertThat(read(day, "$.paidOut")).isEqualTo("0.00");
		assertThat(read(day, "$.change")).isEqualTo("0.00");
	}

	@ParameterizedTest
	@ValueSource(strings = { "2026-02-30", "2026-2-3", "12.24.26", "yesterday" })
	void refusesSomethingThatIsNotADate(String date) {
		assertThat(day(agentTokenOf("Counter Idle Agent"), date)).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void customersCannotSeeTheCounter() {
		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/entries")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/today")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/days/2026-12-24")).hasStatus(HttpStatus.FORBIDDEN);
	}

	private MvcTestResult day(String token, String date) {
		return this.wallet.getWithToken(token, "/api/counter/days/" + date);
	}

	/** For example "100.00 - 30.00 = 70.00". */
	private String totals(String token, LocalDate date) {
		MvcTestResult day = day(token, date.toString());
		return read(day, "$.received") + " - " + read(day, "$.paidOut") + " = " + read(day, "$.change");
	}

	private MvcTestResult entries(String token, String before) {
		return this.wallet.getWithToken(token, "/api/counter/entries" + ((before != null) ? "?before=" + before : ""));
	}

	private static List<String> idsOf(MvcTestResult list) {
		return JsonPath.read(body(list), "$.items[*].transactionId");
	}

	private List<String> allCashInsOf(UUID agentId) {
		return this.jdbc.sql("SELECT id::text FROM ledger_transactions WHERE requested_by = ? ORDER BY created_at DESC, id")
			.param(agentId)
			.query(String.class)
			.list();
	}

	/** Makes the person an agent. The role is in the token, so it takes a new login. */
	private String agentTokenOf(String person) {
		this.jdbc.sql("UPDATE users SET role = 'AGENT' WHERE id = ?").param(this.wallet.userId(person)).update();
		return read(this.wallet.login(this.wallet.mobileNumberOf(person), WalletApi.PASSWORD), "$.accessToken");
	}

	/** In PostgreSQL, now() is the start of the transaction. */
	private void insertCashInsAtTheSameTime(int count, UUID accountId, UUID agentId) {
		this.tx.executeWithoutResult((status) -> {
			for (int i = 0; i < count; i++) {
				insertCashIn("0 hours", accountId, agentId);
			}
		});
	}

	/** Ledger rows can't be changed afterwards, so an old one has to be inserted as old. */
	private UUID insertCashIn(String age, UUID accountId, UUID agentId) {
		UUID id = UUID.randomUUID();
		this.tx.executeWithoutResult((status) -> insertCashIn(id, age, accountId, agentId));
		return id;
	}

	private void insertCashIn(UUID id, String age, UUID accountId, UUID agentId) {
		this.jdbc.sql("""
				INSERT INTO ledger_transactions
				    (id, type, amount, requested_by, idempotency_key, request_fingerprint, created_at)
				VALUES (?, 'CASH_IN', 1000, ?, ?, 'test', now() - ?::interval)
				""").params(id, agentId, newKey(), age).update();
		this.jdbc.sql("""
				WITH changed AS (
				    UPDATE accounts SET balance = balance + CASE WHEN type = 'SYSTEM' THEN -1000 ELSE 1000 END
				    WHERE id IN (?, ?) RETURNING id, type, balance)
				INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
				SELECT ?, id, CASE WHEN type = 'SYSTEM' THEN -1000 ELSE 1000 END, balance FROM changed
				""").params(LedgerService.CASH_ACCOUNT, accountId, id).update();
	}

	/** Through the API, only a cash-in of the last 15 minutes can be taken back, which is rarely one of yesterday. */
	private void insertReversal(UUID cashIn, UUID accountId, UUID agentId) {
		UUID id = UUID.randomUUID();
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint, reverses, created_at)
					VALUES (?, 'REVERSAL', 1000, ?, ?, 'test', ?, now())
					""").params(id, agentId, newKey(), cashIn).update();
			this.jdbc.sql("""
					WITH changed AS (
					    UPDATE accounts SET balance = balance + CASE WHEN type = 'SYSTEM' THEN 1000 ELSE -1000 END
					    WHERE id IN (?, ?) RETURNING id, type, balance)
					INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
					SELECT ?, id, CASE WHEN type = 'SYSTEM' THEN 1000 ELSE -1000 END, balance FROM changed
					""").params(LedgerService.CASH_ACCOUNT, accountId, id).update();
		});
	}

	private static Money pesos(String amount) {
		return Money.ofPesos(new BigDecimal(amount));
	}

	private MvcTestResult cashOut(String person, UUID accountId, String amount) {
		String code = read(this.wallet.cashOutCodeAs(person, accountId, amount), "$.code");
		return this.wallet.cashOut(newKey(), person, code);
	}

}
