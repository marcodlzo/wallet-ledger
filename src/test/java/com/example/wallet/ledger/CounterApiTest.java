package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class CounterApiTest {

	@Autowired
	WalletApi wallet;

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
	void customersCannotSeeTheCounter() {
		assertThat(this.wallet.getAs("Counter Ana", "/api/counter/entries")).hasStatus(HttpStatus.FORBIDDEN);
	}

	private MvcTestResult cashOut(String person, UUID accountId, String amount) {
		String code = read(this.wallet.cashOutCodeAs(person, accountId, amount), "$.code");
		return this.wallet.cashOut(newKey(), person, code);
	}

}
