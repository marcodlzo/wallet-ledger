package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class LedgerApiTest {

	@Autowired
	WalletApi wallet;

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

		assertThat(this.wallet.transferAs("Ana", newKey(), LedgerService.CASH_ACCOUNT, ana, "10.00"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.getAs("Ana", "/api/accounts/" + LedgerService.CASH_ACCOUNT))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void nobodyCanSendMoneyToInternalAccounts() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");

		for (UUID internal : CashAccounts.ALL) {
			assertThat(this.wallet.transfer(newKey(), ana, internal, "10.00")).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(this.wallet.cashIn(newKey(), internal, "10.00")).hasStatus(HttpStatus.NOT_FOUND);
		}

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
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
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transfer(null, ana, ben, "10.00")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void cannotSpendFromTheAccountOfAnotherUser() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transferAs("Ben", newKey(), ana, ben, "10.00")).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	@Test
	void onlyAnAgentCanCashIn() {
		UUID ana = this.wallet.openAccount("Ana");

		assertThat(this.wallet.cashInWithToken(this.wallet.tokenOf("Ana"), newKey(), ana, "10.00"))
			.hasStatus(HttpStatus.FORBIDDEN);

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("0.00");
	}

	@Test
	void usersCanPickTheSameIdempotencyKey() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccountWith("Ben", "100.00");
		String key = newKey();

		assertThat(this.wallet.transfer(key, ana, ben, "10.00")).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.transfer(key, ben, ana, "40.00")).hasStatus(HttpStatus.CREATED);

		assertThat(this.wallet.balanceOf(ana)).isEqualTo("130.00");
	}

	@Test
	void listsEntriesNewestFirstWithRunningBalance() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		this.wallet.transfer(newKey(), ana, ben, "30.00");

		MvcTestResult entries = this.wallet.getAs("Ana", "/api/accounts/" + ana + "/entries");

		assertThat(entries).hasStatusOk();
		assertThat(read(entries, "$.items[0].type")).isEqualTo("TRANSFER");
		assertThat(read(entries, "$.items[0].amount")).isEqualTo("-30.00");
		assertThat(read(entries, "$.items[0].balanceAfter")).isEqualTo("70.00");
		assertThat(read(entries, "$.items[1].type")).isEqualTo("CASH_IN");
		assertThat(read(entries, "$.items[1].amount")).isEqualTo("100.00");
	}

	@Test
	void anEntryThatArrivesMeanwhileDoesNotShiftTheNextPage() {
		UUID ana = this.wallet.openAccount("Ana");
		for (String amount : List.of("1.00", "2.00", "3.00", "4.00")) {
			this.wallet.cashIn(newKey(), ana, amount);
		}
		String entries = "/api/accounts/" + ana + "/entries?size=2";
		MvcTestResult newest = this.wallet.getAs("Ana", entries);
		this.wallet.cashIn(newKey(), ana, "5.00");

		MvcTestResult older = this.wallet.getAs("Ana", entries + "&before=" + read(newest, "$.items[1].transactionId"));

		assertThat(amountsOf(newest)).containsExactly("4.00", "3.00");
		assertThat(newest).bodyJson().extractingPath("$.hasNext").isEqualTo(true);
		assertThat(amountsOf(older)).containsExactly("2.00", "1.00");
		assertThat(older).bodyJson().extractingPath("$.hasNext").isEqualTo(false);
	}

	@Test
	void listsOnlyMoneyInOrOnlyMoneyOut() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		this.wallet.transfer(newKey(), ana, ben, "30.00");
		this.wallet.transfer(newKey(), ben, ana, "10.00");
		String entries = "/api/accounts/" + ana + "/entries?direction=";

		assertThat(amountsOf(this.wallet.getAs("Ana", entries + "IN"))).containsExactly("10.00", "100.00");
		assertThat(amountsOf(this.wallet.getAs("Ana", entries + "OUT"))).containsExactly("-30.00");
		assertThat(this.wallet.getAs("Ana", entries + "SIDEWAYS")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void nothingComesBeforeATransactionOfSomeoneElse() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		String other = read(this.wallet.cashIn(newKey(), this.wallet.openAccount("Ben"), "1.00"), "$.transactionId");

		assertThat(amountsOf(this.wallet.getAs("Ana", "/api/accounts/" + ana + "/entries?before=" + other))).isEmpty();
	}

	@Test
	void entriesShowTheMaskedNameOfTheOtherPerson() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		this.wallet.transfer(newKey(), ana, ben, "30.00");

		MvcTestResult sent = this.wallet.getAs("Ana", "/api/accounts/" + ana + "/entries");
		MvcTestResult received = this.wallet.getAs("Ben", "/api/accounts/" + ben + "/entries");

		assertThat(read(sent, "$.items[0].counterparty")).isEqualTo("Be•••");
		assertThat(read(received, "$.items[0].counterparty")).isEqualTo("An•••");
	}

	@Test
	void bothPeopleSeeTheNoteOfATransfer() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		this.wallet.transferWithNote(newKey(), ana, ben, "30.00", "  Para sa tanghalian ☕ ");

		assertThat(read(this.wallet.getAs("Ana", "/api/accounts/" + ana + "/entries"), "$.items[0].note"))
			.isEqualTo("Para sa tanghalian ☕");
		assertThat(read(this.wallet.getAs("Ben", "/api/accounts/" + ben + "/entries"), "$.items[0].note"))
			.isEqualTo("Para sa tanghalian ☕");
	}

	@Test
	void rejectsANoteThatIsTooLong() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transferWithNote(newKey(), ana, ben, "30.00", "x".repeat(101)))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(this.wallet.transferWithNote(newKey(), ana, ben, "30.00", "x".repeat(100)))
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	void aPaymentWithAnEmojiCanBeRetried() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();
		MvcTestResult first = this.wallet.transferWithNote(key, ana, ben, "30.00", "Salamat \\ud83d\\ude00");

		MvcTestResult retry = this.wallet.transferWithNote(key, ana, ben, "30.00", "Salamat 😀");

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(read(first, "$.transactionId"));
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("70.00");
		assertThat(read(this.wallet.getAs("Ben", "/api/accounts/" + ben + "/entries"), "$.items[0].note"))
			.isEqualTo("Salamat 😀");
	}

	/** It would not be stored as it was sent, so a retry would look like a different payment. */
	@ParameterizedTest
	@ValueSource(strings = { "Salamat \\ud83d", "\\ude00 Salamat", "\\ude00\\ud83d" })
	void rejectsANoteWithHalfAnEmoji(String note) {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");

		assertThat(this.wallet.transferWithNote(newKey(), ana, ben, "30.00", note)).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	@Test
	void theSameKeyWithAnotherNoteIsADifferentRequest() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");
		UUID ben = this.wallet.openAccount("Ben");
		String key = newKey();
		this.wallet.transferWithNote(key, ana, ben, "30.00", "Lunch");

		assertThat(this.wallet.transferWithNote(key, ana, ben, "30.00", "Dinner"))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.transferWithNote(key, ana, ben, "30.00", "Lunch")).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void aCashInHasNoCounterparty() {
		UUID ana = this.wallet.openAccountWith("Ana", "100.00");

		MvcTestResult entries = this.wallet.getAs("Ana", "/api/accounts/" + ana + "/entries");

		assertThat(read(entries, "$.items[0].counterparty")).isNull();
	}

	private static List<String> amountsOf(MvcTestResult entries) {
		return JsonPath.read(WalletApi.body(entries), "$.items[*].amount");
	}

}
