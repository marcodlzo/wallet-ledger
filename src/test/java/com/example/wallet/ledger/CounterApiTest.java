package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.ledger.CashDrawer.Totals;
import com.example.wallet.money.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class CounterApiTest {

	private static final Totals NOTHING = new Totals(pesos("0"), pesos("0"), pesos("0"));

	@Autowired
	WalletApi wallet;

	@Autowired
	LedgerService ledger;

	@Autowired
	CashDrawer drawer;

	@Test
	void theAgentSeesTheirLatestCashInsAndCashOutsFirst() {
		UUID ana = this.wallet.openAccount("Counter Ana");
		this.wallet.cashIn(newKey(), ana, "100.00");
		MvcTestResult cashOut = cashOut("Counter Ana", ana, "30.00");

		MvcTestResult list = this.wallet.getAsAgent("/api/counter/entries");

		assertThat(list).hasStatusOk();
		assertThat(read(list, "$[0].transactionId")).isEqualTo(read(cashOut, "$.transactionId"));
		assertThat(read(list, "$[0].type")).isEqualTo("CASH_OUT");
		assertThat(read(list, "$[0].customer")).isEqualTo("Co••• A.");
		assertThat(read(list, "$[0].amount")).isEqualTo("30.00");
		assertThat(read(list, "$[1].type")).isEqualTo("CASH_IN");
		assertThat(read(list, "$[1].amount")).isEqualTo("100.00");
		assertThat(list).bodyJson().extractingPath("$[1].reversed").isEqualTo(false);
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

		Instant now = Instant.now();
		assertThat(this.drawer.totalsOn(agent, now))
			.isEqualTo(new Totals(pesos("600.00"), pesos("530.50"), pesos("69.50")));
		assertThat(this.drawer.totalsOn(agent, now.plus(1, ChronoUnit.DAYS))).isEqualTo(NOTHING);
		assertThat(this.drawer.totalsOn(agent, now.minus(1, ChronoUnit.DAYS))).isEqualTo(NOTHING);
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
	void customersCannotSeeTheCounter() {
		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/entries")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/today")).hasStatus(HttpStatus.FORBIDDEN);
	}

	private static Money pesos(String amount) {
		return Money.ofPesos(new BigDecimal(amount));
	}

	private MvcTestResult cashOut(String person, UUID accountId, String amount) {
		String code = read(this.wallet.cashOutCodeAs(person, accountId, amount), "$.code");
		return this.wallet.cashOut(newKey(), person, code);
	}

}
