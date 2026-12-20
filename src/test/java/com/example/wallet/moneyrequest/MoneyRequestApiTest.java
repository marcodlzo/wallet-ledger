package com.example.wallet.moneyrequest;

import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class MoneyRequestApiTest {

	private static final String REQUESTS = "/api/money-requests";

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Test
	void bothPeopleSeeTheRequestWithAMaskedName() {
		UUID ana = this.wallet.openAccount("Request Ana");
		this.wallet.openAccount("Asked Ben");

		MvcTestResult asked = this.wallet.askForMoney(newKey(), ana, "Asked Ben", "250.00", "Merienda");

		assertThat(asked).hasStatus(HttpStatus.CREATED);
		assertThat(read(asked, "$.person")).isEqualTo("As••• B.");
		MvcTestResult seenByAna = this.wallet.getAs("Request Ana", REQUESTS);
		MvcTestResult seenByBen = this.wallet.getAs("Asked Ben", REQUESTS);
		assertThat(read(seenByAna, "$.byYou[0].person")).isEqualTo("As••• B.");
		assertThat(read(seenByAna, "$.byYou[0].status")).isEqualTo("OPEN");
		assertThat(read(seenByBen, "$.toYou[0].id")).isEqualTo(read(asked, "$.id"));
		assertThat(read(seenByBen, "$.toYou[0].person")).isEqualTo("Re••• A.");
		assertThat(read(seenByBen, "$.toYou[0].amount")).isEqualTo("250.00");
		assertThat(read(seenByBen, "$.toYou[0].note")).isEqualTo("Merienda");
		assertThat(body(seenByAna)).doesNotContain("Asked Ben", this.wallet.mobileNumberOf("Asked Ben"));
		assertThat(body(seenByBen)).doesNotContain("Request Ana", this.wallet.mobileNumberOf("Request Ana"));
	}

	@Test
	void aRequestIsOpenForSevenDays() {
		UUID ana = this.wallet.openAccount("Request Week");
		this.wallet.openAccount("Asked Week");
		MvcTestResult asked = this.wallet.askForMoney(newKey(), ana, "Asked Week", "250.00", "");
		Duration open = Duration.between(Instant.parse(read(asked, "$.createdAt")),
				Instant.parse(read(asked, "$.expiresAt")));

		expire(asked, "1 minute");

		assertThat(open).isEqualTo(Duration.ofDays(7));
		assertThat(listOf("Asked Week", "toYou")).isEmpty();
		assertThat(read(this.wallet.getAs("Request Week", REQUESTS), "$.byYou[0].status")).isEqualTo("EXPIRED");
	}

	@Test
	void aRequestThatEndedDaysAgoIsNoLongerListed() {
		UUID ana = this.wallet.openAccount("Request Old");
		this.wallet.openAccount("Asked Old");
		MvcTestResult asked = this.wallet.askForMoney(newKey(), ana, "Asked Old", "250.00", "");

		expire(asked, "73 hours");

		assertThat(listOf("Request Old", "byYou")).isEmpty();
	}

	/** Otherwise a lost reply would leave two requests, and the other person might pay both. */
	@Test
	void aRetryWithTheSameKeyAsksOnce() {
		UUID ana = this.wallet.openAccount("Request Retry");
		this.wallet.openAccount("Asked Retry");
		String key = newKey();
		MvcTestResult first = this.wallet.askForMoney(key, ana, "Asked Retry", "250.00", "Merienda");

		MvcTestResult retry = this.wallet.askForMoney(key, ana, "Asked Retry", "250.00", "Merienda");
		MvcTestResult different = this.wallet.askForMoney(key, ana, "Asked Retry", "260.00", "Merienda");

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.id")).isEqualTo(read(first, "$.id"));
		assertThat(different).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(different, "$.title")).isEqualTo("Idempotency key reused");
		assertThat(listOf("Asked Retry", "toYou")).hasSize(1);
	}

	@Test
	void nobodyCanAskThemselves() {
		UUID ana = this.wallet.openAccount("Request Self");

		assertThat(this.wallet.askForMoney(newKey(), ana, "Request Self", "250.00", ""))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void nobodyCanBeFloodedWithRequests() {
		UUID ana = this.wallet.openAccount("Request Flood");
		this.wallet.openAccount("Asked Flood");
		this.wallet.openAccount("Asked Once");
		for (int i = 0; i < 5; i++) {
			assertThat(this.wallet.askForMoney(newKey(), ana, "Asked Flood", "1.00", "")).hasStatus(HttpStatus.CREATED);
		}

		assertThat(this.wallet.askForMoney(newKey(), ana, "Asked Flood", "1.00", ""))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.askForMoney(newKey(), ana, "Asked Once", "1.00", "")).hasStatus(HttpStatus.CREATED);
		assertThat(listOf("Asked Flood", "toYou")).hasSize(5);
	}

	@Test
	void askingManyPeopleIsLimitedToo() {
		UUID ana = this.wallet.openAccount("Request Spam");
		for (int i = 0; i < 20; i++) {
			String stranger = "Asked Stranger " + i % 4;
			this.wallet.openAccount(stranger);
			assertThat(this.wallet.askForMoney(newKey(), ana, stranger, "1.00", "")).hasStatus(HttpStatus.CREATED);
		}
		this.wallet.openAccount("Asked Last");

		assertThat(this.wallet.askForMoney(newKey(), ana, "Asked Last", "1.00", ""))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void theOtherPersonNeedsAWallet() {
		UUID ana = this.wallet.openAccount("Request Nobody");
		String json = "{\"accountId\":\"%s\",\"mobileNumber\":\"%s\",\"amount\":\"1.00\"}".formatted(ana,
				newMobileNumber());

		assertThat(this.wallet.askForMoneyWithToken(this.wallet.tokenOf("Request Nobody"), newKey(), json))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void theMoneyCanOnlyGoToAnAccountOfThePersonWhoAsks() {
		UUID someoneElse = this.wallet.openAccount("Request Bystander");
		this.wallet.openAccount("Asked Owner");
		String json = "{\"accountId\":\"%s\",\"mobileNumber\":\"%s\",\"amount\":\"1.00\"}".formatted(someoneElse,
				this.wallet.mobileNumberOf("Asked Owner"));

		assertThat(this.wallet.askForMoneyWithToken(this.wallet.tokenOf("Request Thief"), newKey(), json))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-5.00", "0.001", "99999999999999999999" })
	void rejectsInvalidAmounts(String amount) {
		UUID ana = this.wallet.openAccount("Request Amount");
		this.wallet.openAccount("Asked Amount");

		assertThat(this.wallet.askForMoney(newKey(), ana, "Asked Amount", amount, ""))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	private List<?> listOf(String person, String list) {
		return JsonPath.read(body(this.wallet.getAs(person, REQUESTS)), "$." + list);
	}

	private void expire(MvcTestResult asked, String ago) {
		this.jdbc.sql("UPDATE money_requests SET expires_at = now() - ?::interval WHERE id = ?::uuid")
			.params(ago, read(asked, "$.id"))
			.update();
	}

}
