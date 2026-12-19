package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class LedgerApiTest {

	@Autowired
	MockMvcTester mvc;

	WalletApi wallet;

	@BeforeEach
	void setUp() {
		this.wallet = new WalletApi(this.mvc);
	}

	@Test
	void cashInIncreasesTheBalance() {
		UUID ana = this.wallet.openAccount("Ana");

		assertThat(this.wallet.cashIn(newKey(), ana, "500.25")).hasStatus(HttpStatus.CREATED);

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("500.25");
	}

	@Test
	void transferMovesMoneyBetweenAccounts() {
		UUID ana = this.wallet.openAccountWith("Ana", "500.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transfer(newKey(), ana, ben, "120.75")).hasStatus(HttpStatus.CREATED);

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("379.25");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("120.75");
	}

	@Test
	void rejectsATransferLargerThanTheBalance() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transfer(newKey(), ana, ben, "100.01")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.bodyJson()
			.extractingPath("$.title")
			.isEqualTo("Insufficient funds");

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("0.00");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-5.00", "0.001", "99999999999999999999" })
	void rejectsInvalidAmounts(String amount) {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transfer(newKey(), ana, ben, amount)).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void rejectsATransferToTheSameAccount() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");

		assertThat(this.wallet.transfer(newKey(), ana, ana, "10.00")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void rejectsATransferToAnUnknownAccount() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");

		assertThat(this.wallet.transfer(newKey(), ana, UUID.randomUUID(), "10.00")).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	@Test
	void doesNotExposeInternalAccounts() {
		UUID ana = this.wallet.openAccount("Ana");

		assertThat(this.wallet.transfer(newKey(), LedgerService.CASH_IN_ACCOUNT, ana, "10.00"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.mvc.get().uri("/api/accounts/{id}", LedgerService.CASH_IN_ACCOUNT))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void retryingWithTheSameKeyMovesMoneyOnce() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();

		MvcTestResult first = this.wallet.transfer(key, ana, ben, "30.00");
		MvcTestResult retry = this.wallet.transfer(key, ana, ben, "30.00");

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(read(first, "$.transactionId"));
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("70.00");
	}

	@Test
	void rejectsReusingAKeyForADifferentRequest() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();
		this.wallet.transfer(key, ana, ben, "30.00");

		assertThat(this.wallet.transfer(key, ana, ben, "40.00")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.bodyJson()
			.extractingPath("$.title")
			.isEqualTo("Idempotency key reused");

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("70.00");
	}

	@Test
	void aFailedTransferDoesNotUseUpItsKey() {
		UUID ana = this.wallet.openAccount("Ana");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();
		this.wallet.transfer(key, ana, ben, "50.00");
		this.wallet.cashIn(newKey(), ana, "50.00");

		assertThat(this.wallet.transfer(key, ana, ben, "50.00")).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void requiresAnIdempotencyKey() {
		UUID ana = this.wallet.openAccount("Ana");

		assertThat(this.mvc.post()
			.uri("/api/cash-ins")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"accountId\":\"%s\",\"amount\":\"10.00\"}".formatted(ana))).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void listsEntriesNewestFirstWithRunningBalance() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		this.wallet.transfer(newKey(), ana, ben, "30.00");

		MvcTestResult entries = this.wallet.entries(ana);

		assertThat(entries).hasStatusOk();
		assertThat(read(entries, "$.items[0].type")).isEqualTo("TRANSFER");
		assertThat(read(entries, "$.items[0].amount")).isEqualTo("-30.00");
		assertThat(read(entries, "$.items[0].balanceAfter")).isEqualTo("70.00");
		assertThat(read(entries, "$.items[1].type")).isEqualTo("CASH_IN");
		assertThat(read(entries, "$.items[1].amount")).isEqualTo("100.00");
	}

}
