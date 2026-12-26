package com.example.wallet.moneyrequest;

import static com.example.wallet.DatabaseLocks.waitUntilSomeoneIsBlockedByThisTransaction;
import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.account.AccountRepository;
import com.example.wallet.money.Money;
import com.example.wallet.user.UserService;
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
class MoneyRequestApiTest {

	private static final String REQUESTS = "/api/money-requests";

	private static final String BLOCKED = "/api/blocked-people";

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	AccountRepository accounts;

	@Autowired
	TransactionTemplate tx;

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
	void aRequestWithAnEmojiCanBeRetriedButHalfAnEmojiIsRefused() {
		UUID ana = this.wallet.openAccount("Request Emoji");
		this.wallet.openAccount("Asked Emoji");
		String key = newKey();
		MvcTestResult first = this.wallet.askForMoney(key, ana, "Asked Emoji", "250.00", "Merienda 😀");

		MvcTestResult retry = this.wallet.askForMoney(key, ana, "Asked Emoji", "250.00", "Merienda 😀");
		MvcTestResult half = this.wallet.askForMoney(newKey(), ana, "Asked Emoji", "250.00", "Merienda \\ud83d");

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.id")).isEqualTo(read(first, "$.id"));
		assertThat(half).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(listOf("Asked Emoji", "toYou")).hasSize(1);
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

	/** Otherwise someone whose last request had a lost reply would not know whether it was sent. */
	@Test
	void aRetryDoesNotCountAsAnotherRequest() {
		UUID ana = this.wallet.openAccount("Request Fifth");
		this.wallet.openAccount("Asked Fifth");
		for (int i = 0; i < 4; i++) {
			ask(ana, "Asked Fifth", "1.00", "");
		}
		String key = newKey();
		MvcTestResult fifth = this.wallet.askForMoney(key, ana, "Asked Fifth", "1.00", "");

		MvcTestResult retry = this.wallet.askForMoney(key, ana, "Asked Fifth", "1.00", "");
		MvcTestResult different = this.wallet.askForMoney(key, ana, "Asked Fifth", "2.00", "");
		MvcTestResult sixth = this.wallet.askForMoney(newKey(), ana, "Asked Fifth", "1.00", "");

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.id")).isEqualTo(read(fifth, "$.id"));
		assertThat(different).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(different, "$.title")).isEqualTo("Idempotency key reused");
		assertThat(sixth).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	/** Otherwise one used key would be enough to try all mobile numbers. */
	@Test
	void aUsedKeyDoesNotTellWhichNumbersExist() {
		UUID ana = this.wallet.openAccount("Request Prober");
		this.wallet.openAccount("Asked Known");
		this.wallet.openAccount("Asked Hidden");
		String key = newKey();
		this.wallet.askForMoney(key, ana, "Asked Known", "1.00", "");
		String unknown = "{\"accountId\":\"%s\",\"mobileNumber\":\"%s\",\"amount\":\"1.00\"}".formatted(ana,
				newMobileNumber());

		assertThat(this.wallet.askForMoney(key, ana, "Asked Hidden", "1.00", ""))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		for (int i = 0; i < 18; i++) {
			assertThat(this.wallet.askForMoneyWithToken(this.wallet.tokenOf("Request Prober"), key, unknown))
				.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		}

		assertThat(this.wallet.askForMoneyWithToken(this.wallet.tokenOf("Request Prober"), key, unknown))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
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

	@Test
	void payingARequestIsATransferThatClosesIt() {
		UUID ana = this.wallet.openAccount("Request Happy");
		UUID ben = this.wallet.openAccountWith("Asked Happy", "1000.00");
		String request = ask(ana, "Asked Happy", "250.00", "Merienda");

		MvcTestResult payment = this.wallet.payRequest(newKey(), request, ben);

		assertThat(payment).hasStatus(HttpStatus.CREATED);
		assertThat(read(payment, "$.type")).isEqualTo("TRANSFER");
		assertThat(read(payment, "$.amount")).isEqualTo("250.00");
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("250.00");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("750.00");
		MvcTestResult entries = this.wallet.getAs("Request Happy", "/api/accounts/" + ana + "/entries");
		assertThat(read(entries, "$.items[0].counterparty")).isEqualTo("As••• H.");
		assertThat(read(entries, "$.items[0].note")).isEqualTo("Merienda");
		assertThat(listOf("Asked Happy", "toYou")).isEmpty();
		assertThat(read(this.wallet.getAs("Request Happy", REQUESTS), "$.byYou[0].status")).isEqualTo("PAID");
	}

	@Test
	void aRequestIsPaidOnceButTheSamePaymentCanBeRetried() {
		UUID ana = this.wallet.openAccount("Request Once");
		UUID ben = this.wallet.openAccountWith("Asked Payer", "1000.00");
		String request = ask(ana, "Asked Payer", "250.00", "Merienda");
		String key = newKey();
		MvcTestResult first = this.wallet.payRequest(key, request, ben);

		MvcTestResult retry = this.wallet.payRequest(key, request, ben);
		MvcTestResult again = this.wallet.payRequest(newKey(), request, ben);

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(read(first, "$.transactionId"));
		assertThat(again).hasStatus(HttpStatus.CONFLICT);
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("750.00");
	}

	@Test
	void parallelPaymentsPayARequestOnce() {
		UUID ana = this.wallet.openAccount("Request Parallel");
		UUID ben = this.wallet.openAccountWith("Asked Parallel", "1000.00");
		String request = ask(ana, "Asked Parallel", "100.00", "");
		AtomicInteger paid = new AtomicInteger();

		IntStream.range(0, 10).parallel().forEach((i) -> {
			if (this.wallet.payRequest(newKey(), request, ben).getResponse().getStatus() == 201) {
				paid.incrementAndGet();
			}
		});

		assertThat(paid).hasValue(1);
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("900.00");
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	/** Two requests can look the same. The reply to the second must not be the receipt of the first. */
	@Test
	void oneKeyCannotPayTwoRequests() {
		UUID ana = this.wallet.openAccount("Request Twice");
		UUID ben = this.wallet.openAccountWith("Asked Twice", "1000.00");
		String request = ask(ana, "Asked Twice", "100.00", "Load");
		String sameAgain = ask(ana, "Asked Twice", "100.00", "Load");
		String key = newKey();
		this.wallet.payRequest(key, request, ben);

		MvcTestResult reused = this.wallet.payRequest(key, sameAgain, ben);

		assertThat(reused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(reused, "$.title")).isEqualTo("Idempotency key reused");
		assertThat(this.wallet.payRequest(newKey(), sameAgain, ben)).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("800.00");
	}

	@Test
	void aRefusedPaymentLeavesTheRequestOpen() {
		UUID ana = this.wallet.openAccount("Request Patient");
		UUID ben = this.wallet.openAccountWith("Asked Broke", "99.99");
		String request = ask(ana, "Asked Broke", "100.00", "");
		String key = newKey();

		MvcTestResult refused = this.wallet.payRequest(key, request, ben);

		assertThat(refused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(refused, "$.title")).isEqualTo("Insufficient funds");
		assertThat(listOf("Asked Broke", "toYou")).hasSize(1);
		this.wallet.cashIn(newKey(), ben, "0.01");
		assertThat(this.wallet.payRequest(key, request, ben)).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo("100.00");
	}

	@Test
	void paymentsOfRequestsCountForTheDailyLimit() {
		UUID ana = this.wallet.openAccount("Request Limit");
		UUID ben = this.wallet.openAccountWith("Asked Limit", "90000.00");
		this.wallet.transfer(newKey(), ben, ana, "30000.00");

		MvcTestResult tooMuch = this.wallet.payRequest(newKey(), ask(ana, "Asked Limit", "20000.01", ""), ben);
		MvcTestResult rest = this.wallet.payRequest(newKey(), ask(ana, "Asked Limit", "20000.00", ""), ben);

		assertThat(tooMuch).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(tooMuch, "$.title")).isEqualTo("Daily limit reached");
		assertThat(rest).hasStatus(HttpStatus.CREATED);
		assertThat(read(this.wallet.getAs("Asked Limit", "/api/transfer-limit"), "$.remaining")).isEqualTo("0.00");
	}

	@Test
	void onlyThePersonWhoWasAskedCanPay() {
		UUID ana = this.wallet.openAccountWith("Request Private", "1000.00");
		UUID ben = this.wallet.openAccountWith("Asked Private", "1000.00");
		UUID stranger = this.wallet.openAccountWith("Request Stranger", "1000.00");
		String request = ask(ana, "Asked Private", "100.00", "");

		assertThat(this.wallet.payRequest(newKey(), request, ana)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.payRequest(newKey(), request, stranger)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.payRequestAs("Asked Private", newKey(), request, stranger))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.balanceOf(stranger)).isEqualTo("1000.00");
		assertThat(this.wallet.payRequest(newKey(), request, ben)).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void anExpiredRequestCannotBePaid() {
		UUID ana = this.wallet.openAccount("Request Late");
		UUID ben = this.wallet.openAccountWith("Asked Late", "1000.00");
		MvcTestResult asked = this.wallet.askForMoney(newKey(), ana, "Asked Late", "100.00", "");
		// The clock of the database can be a little ahead of the one of the application.
		expire(asked, "1 minute");

		MvcTestResult payment = this.wallet.payRequest(newKey(), read(asked, "$.id"), ben);

		assertThat(payment).hasStatus(HttpStatus.CONFLICT);
		assertThat(read(payment, "$.title")).isEqualTo("Request closed");
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
	}

	@Test
	void aDeclinedRequestCannotBePaid() {
		UUID ana = this.wallet.openAccount("Request Refused");
		UUID ben = this.wallet.openAccountWith("Asked Refuser", "1000.00");
		String request = ask(ana, "Asked Refuser", "100.00", "");

		assertThat(decline("Asked Refuser", request)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.payRequest(newKey(), request, ben)).hasStatus(HttpStatus.CONFLICT);
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
		assertThat(listOf("Asked Refuser", "toYou")).isEmpty();
		assertThat(read(this.wallet.getAs("Request Refused", REQUESTS), "$.byYou[0].status")).isEqualTo("DECLINED");
		assertThat(decline("Asked Refuser", request)).as("after a lost reply").hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void aCancelledRequestCannotBePaid() {
		UUID ana = this.wallet.openAccount("Request Regret");
		UUID ben = this.wallet.openAccountWith("Asked Wrongly", "1000.00");
		String request = ask(ana, "Asked Wrongly", "100.00", "");

		assertThat(cancel("Request Regret", request)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.payRequest(newKey(), request, ben)).hasStatus(HttpStatus.CONFLICT);
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
		assertThat(listOf("Asked Wrongly", "toYou")).isEmpty();
		assertThat(listOf("Request Regret", "byYou")).isEmpty();
		assertThat(cancel("Request Regret", request)).as("after a lost reply").hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void aPaidRequestCannotBeDeclinedOrCancelled() {
		UUID ana = this.wallet.openAccount("Request Done");
		UUID ben = this.wallet.openAccountWith("Asked Done", "1000.00");
		String request = ask(ana, "Asked Done", "100.00", "");
		this.wallet.payRequest(newKey(), request, ben);

		assertThat(decline("Asked Done", request)).hasStatus(HttpStatus.CONFLICT);
		assertThat(cancel("Request Done", request)).hasStatus(HttpStatus.CONFLICT);
		assertThat(read(this.wallet.getAs("Request Done", REQUESTS), "$.byYou[0].status")).isEqualTo("PAID");
	}

	@Test
	void onlyThePersonWhoWasAskedDeclinesAndOnlyThePersonWhoAskedCancels() {
		UUID ana = this.wallet.openAccount("Request Role");
		UUID ben = this.wallet.openAccountWith("Asked Role", "1000.00");
		String request = ask(ana, "Asked Role", "100.00", "");

		assertThat(decline("Request Role", request)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(decline("Request Stranger", request)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(cancel("Asked Role", request)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(cancel("Request Stranger", request)).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(this.wallet.payRequest(newKey(), request, ben)).hasStatus(HttpStatus.CREATED);
	}

	/** Whoever is first decides. The money moves if and only if the payment was first. */
	@Test
	void payingAndCancellingAtOnceHaveOneWinner() {
		UUID ana = this.wallet.openAccount("Request Race");
		UUID ben = this.wallet.openAccountWith("Asked Race", "1000.00");
		// Not more than the limit for requests to one person.
		List<String> requests = IntStream.range(0, 5).mapToObj((i) -> ask(ana, "Asked Race", "100.00", "")).toList();
		AtomicInteger paid = new AtomicInteger();
		AtomicInteger cancelled = new AtomicInteger();

		IntStream.range(0, 10).parallel().forEach((i) -> {
			String request = requests.get(i / 2);
			if (i % 2 == 0) {
				paid.addAndGet((this.wallet.payRequest(newKey(), request, ben).getResponse().getStatus() == 201) ? 1 : 0);
			}
			else {
				cancelled.addAndGet((cancel("Request Race", request).getResponse().getStatus() == 204) ? 1 : 0);
			}
		});

		assertThat(paid.get() + cancelled.get()).isEqualTo(5);
		assertThat(this.wallet.balanceOf(ana)).isEqualTo(new Money(paid.get() * 10_000L).toString());
	}

	/**
	 * Whoever needs both locks takes them in this order, so two of them never wait for each other.
	 * Here that is a transaction that locks the user, and changes the request while the payment waits.
	 */
	@Test
	void payingLocksTheUserBeforeTheRequest() throws Exception {
		UUID ana = this.wallet.openAccount("Request Order");
		UUID ben = this.wallet.openAccountWith("Asked Order", "1000.00");
		MvcTestResult asked = this.wallet.askForMoney(newKey(), ana, "Asked Order", "100.00", "");
		UUID payer = this.wallet.userId("Asked Order");

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<MvcTestResult> payment = this.tx.execute((status) -> {
				this.users.lock(payer);
				Future<MvcTestResult> waiting = executor
					.submit(() -> this.wallet.payRequest(newKey(), read(asked, "$.id"), ben));
				waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
				expire(asked, "1 minute");
				return waiting;
			});

			assertThat(payment.get()).hasStatus(HttpStatus.CONFLICT);
		}
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
	}

	@Test
	void decliningOrCancellingTwiceAtOnceIsFine() throws Exception {
		UUID ana = this.wallet.openAccount("Request Double");
		this.wallet.openAccount("Asked Double");
		String declined = ask(ana, "Asked Double", "100.00", "");
		String cancelled = ask(ana, "Asked Double", "100.00", "");

		assertThat(whileClosing(declined, "DECLINED", () -> decline("Asked Double", declined)))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(whileClosing(cancelled, "CANCELLED", () -> cancel("Request Double", cancelled)))
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void decliningWhileTheRequestIsCancelledOrPaidIsRefused() throws Exception {
		UUID ana = this.wallet.openAccount("Request Crossed");
		this.wallet.openAccount("Asked Crossed");
		String cancelled = ask(ana, "Asked Crossed", "100.00", "");
		String paid = ask(ana, "Asked Crossed", "100.00", "");

		assertThat(whileClosing(cancelled, "CANCELLED", () -> decline("Asked Crossed", cancelled)))
			.hasStatus(HttpStatus.CONFLICT);
		assertThat(whileClosing(paid, "PAID", () -> decline("Asked Crossed", paid))).hasStatus(HttpStatus.CONFLICT);
	}

	/** Unlike declining, a second payment with another key must not look as if it moved money. */
	@Test
	void payingWhileTheRequestIsPaidIsRefused() throws Exception {
		UUID ana = this.wallet.openAccount("Request Paid");
		UUID ben = this.wallet.openAccountWith("Asked Paid", "1000.00");
		String request = ask(ana, "Asked Paid", "100.00", "");

		assertThat(whileClosing(request, "PAID", () -> this.wallet.payRequest(newKey(), request, ben)))
			.hasStatus(HttpStatus.CONFLICT);
		assertThat(this.wallet.balanceOf(ben)).isEqualTo("1000.00");
	}

	@Test
	void blockingDeclinesEveryOpenRequestOfThatPerson() {
		UUID ana = this.wallet.openAccount("Block Pest");
		UUID friend = this.wallet.openAccount("Block Friend");
		UUID ben = this.wallet.openAccountWith("Block Ben", "1000.00");
		String request = ask(ana, "Block Ben", "100.00", "");
		String other = ask(ana, "Block Ben", "200.00", "");
		String fromFriend = ask(friend, "Block Ben", "300.00", "");

		assertThat(block("Block Ben", request)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(idsOf("Block Ben", "toYou")).containsExactly(fromFriend);
		assertThat(statusesOf("Block Pest")).containsExactly("DECLINED", "DECLINED");
		assertThat(this.wallet.payRequest(newKey(), other, ben)).hasStatus(HttpStatus.CONFLICT);
	}

	/** The person who asks could otherwise find out, and go on with another number. */
	@Test
	void aBlockedPersonSeesARequestThatNobodyAnswers() {
		UUID ana = this.wallet.openAccount("Block Curious");
		UUID ben = this.wallet.openAccountWith("Block Quiet", "1000.00");
		this.wallet.openAccount("Block Neutral");
		block("Block Quiet", ask(ana, "Block Quiet", "100.00", ""));

		MvcTestResult withheld = this.wallet.askForMoney(newKey(), ana, "Block Quiet", "200.00", "Please");
		MvcTestResult normal = this.wallet.askForMoney(newKey(), ana, "Block Neutral", "200.00", "Please");

		assertThat(withheld).hasStatus(HttpStatus.CREATED);
		assertThat(read(withheld, "$.status")).isEqualTo("OPEN");
		assertThat(fieldsOf(withheld, "$")).isEqualTo(fieldsOf(normal, "$"));
		assertThat(statusesOf("Block Curious")).containsExactly("OPEN", "OPEN", "DECLINED");
		assertThat(idsOf("Block Quiet", "toYou")).isEmpty();
		String id = read(withheld, "$.id");
		assertThat(this.wallet.payRequest(newKey(), id, ben)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(decline("Block Quiet", id)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(block("Block Quiet", id)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(cancel("Block Curious", id)).hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void aRequestToSomeoneWhoBlockedYouExpiresLikeAnyOther() {
		UUID ana = this.wallet.openAccount("Block Waiter");
		this.wallet.openAccount("Block Silent");
		block("Block Silent", ask(ana, "Block Silent", "100.00", ""));
		MvcTestResult withheld = this.wallet.askForMoney(newKey(), ana, "Block Silent", "200.00", "");

		expire(withheld, "1 minute");

		assertThat(statusesOf("Block Waiter")).containsExactly("EXPIRED", "DECLINED");
	}

	/** A different answer to a retry, or another limit, would tell that something changed. */
	@Test
	void retriesAndLimitsStayTheSameForABlockedPerson() {
		UUID ana = this.wallet.openAccount("Block Eager");
		this.wallet.openAccount("Block Tired");
		block("Block Tired", ask(ana, "Block Tired", "1.00", ""));
		String key = newKey();
		MvcTestResult first = this.wallet.askForMoney(key, ana, "Block Tired", "1.00", "");

		MvcTestResult retry = this.wallet.askForMoney(key, ana, "Block Tired", "1.00", "");
		MvcTestResult different = this.wallet.askForMoney(key, ana, "Block Tired", "2.00", "");

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(body(retry)).isEqualTo(body(first));
		assertThat(different).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		for (int i = 0; i < 3; i++) {
			assertThat(this.wallet.askForMoney(newKey(), ana, "Block Tired", "1.00", "")).hasStatus(HttpStatus.CREATED);
		}
		assertThat(this.wallet.askForMoney(newKey(), ana, "Block Tired", "1.00", ""))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void blockingTwiceIsFineAndDeclinesNothingThatWasWithheld() {
		UUID ana = this.wallet.openAccount("Block Again");
		this.wallet.openAccount("Block Sure");
		String request = ask(ana, "Block Sure", "100.00", "");
		String other = ask(ana, "Block Sure", "100.00", "");
		block("Block Sure", request);
		ask(ana, "Block Sure", "200.00", "");

		assertThat(block("Block Sure", request)).as("after a lost reply").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(block("Block Sure", other)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(statusesOf("Block Again")).containsExactly("OPEN", "DECLINED", "DECLINED");
	}

	/** Otherwise someone could ask and cancel at once, and never be blocked. */
	@Test
	void aClosedRequestIsEnoughToBlockThePersonWhoAsked() {
		UUID ana = this.wallet.openAccount("Block Slippery");
		UUID ben = this.wallet.openAccountWith("Block Slow", "1000.00");
		String cancelled = ask(ana, "Block Slow", "100.00", "");
		String paid = ask(ana, "Block Slow", "100.00", "");
		cancel("Block Slippery", cancelled);
		this.wallet.payRequest(newKey(), paid, ben);

		assertThat(block("Block Slow", cancelled)).hasStatus(HttpStatus.NO_CONTENT);

		ask(ana, "Block Slow", "200.00", "");
		assertThat(idsOf("Block Slow", "toYou")).isEmpty();
		assertThat(statusesOf("Block Slippery")).containsExactly("OPEN", "PAID");
	}

	@Test
	void onlyThePersonWhoWasAskedCanBlock() {
		UUID ana = this.wallet.openAccount("Block Asker");
		this.wallet.openAccount("Block Owner");
		String request = ask(ana, "Block Owner", "100.00", "");

		assertThat(block("Block Asker", request)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(block("Request Stranger", request)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(block("Block Owner", UUID.randomUUID().toString())).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(idsOf("Block Owner", "toYou")).containsExactly(request);
	}

	@Test
	void aBlockOnlyStopsRequestsInOneDirection() {
		UUID ana = this.wallet.openAccountWith("Block Left", "1000.00");
		UUID ben = this.wallet.openAccountWith("Block Right", "1000.00");
		block("Block Right", ask(ana, "Block Right", "100.00", ""));

		String fromBen = ask(ben, "Block Left", "50.00", "");

		assertThat(idsOf("Block Left", "toYou")).containsExactly(fromBen);
		assertThat(this.wallet.transfer(newKey(), ana, ben, "10.00")).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.transfer(newKey(), ben, ana, "10.00")).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void twoPeopleCanBlockEachOther() {
		UUID ana = this.wallet.openAccount("Block One");
		UUID ben = this.wallet.openAccount("Block Two");
		String toBen = ask(ana, "Block Two", "100.00", "");
		String toAna = ask(ben, "Block One", "100.00", "");

		List<Integer> statuses = Stream.of(List.of("Block Two", toBen), List.of("Block One", toAna))
			.parallel()
			.map((pair) -> block(pair.get(0), pair.get(1)).getResponse().getStatus())
			.toList();

		assertThat(statuses).containsExactly(204, 204);
		ask(ana, "Block Two", "100.00", "");
		ask(ben, "Block One", "100.00", "");
		assertThat(idsOf("Block One", "toYou")).isEmpty();
		assertThat(idsOf("Block Two", "toYou")).isEmpty();
	}

	@Test
	void theListOfBlockedPeopleShowsMaskedNames() {
		UUID ana = this.wallet.openAccount("Listed Ana");
		UUID cara = this.wallet.openAccount("Listed Cara");
		this.wallet.openAccount("Listing Ben");
		block("Listing Ben", ask(ana, "Listing Ben", "100.00", ""));
		block("Listing Ben", ask(cara, "Listing Ben", "100.00", ""));
		block("Listing Ben", ask(ana, "Listing Ben", "100.00", ""));

		MvcTestResult blocked = this.wallet.getAs("Listing Ben", BLOCKED);

		assertThat(JsonPath.<List<String>>read(body(blocked), "$[*].person")).containsExactly("Li••• C.", "Li••• A.");
		assertThat(fieldsOf(blocked, "$[0]")).containsExactlyInAnyOrder("id", "person", "blockedAt");
		assertThat(body(blocked)).doesNotContain(this.wallet.userId("Listed Ana").toString(),
				this.wallet.mobileNumberOf("Listed Ana"));
		assertThat(body(this.wallet.getAs("Listed Ana", BLOCKED))).as("not told").isEqualTo("[]");
	}

	@Test
	void afterUnblockingOnlyNewRequestsArrive() {
		UUID ana = this.wallet.openAccount("Forgiven Ana");
		this.wallet.openAccount("Forgiving Ben");
		block("Forgiving Ben", ask(ana, "Forgiving Ben", "100.00", ""));
		ask(ana, "Forgiving Ben", "200.00", "");
		String block = read(this.wallet.getAs("Forgiving Ben", BLOCKED), "$[0].id");

		assertThat(unblock("Forgiving Ben", block)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(body(this.wallet.getAs("Forgiving Ben", BLOCKED))).isEqualTo("[]");
		assertThat(idsOf("Forgiving Ben", "toYou")).isEmpty();
		String next = ask(ana, "Forgiving Ben", "300.00", "");
		assertThat(idsOf("Forgiving Ben", "toYou")).containsExactly(next);
		assertThat(unblock("Forgiving Ben", block)).as("after a lost reply").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(block("Forgiving Ben", next)).as("again").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(statusesOf("Forgiven Ana")).containsExactly("DECLINED", "OPEN", "DECLINED");
	}

	/** The answer is the same as for a block that ended, so it does not tell that this one exists. */
	@Test
	void nobodyCanEndTheBlockOfSomeoneElse() {
		UUID ana = this.wallet.openAccount("Unwanted Ana");
		this.wallet.openAccount("Firm Ben");
		block("Firm Ben", ask(ana, "Firm Ben", "100.00", ""));
		String block = read(this.wallet.getAs("Firm Ben", BLOCKED), "$[0].id");

		assertThat(unblock("Unwanted Ana", block)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(read(this.wallet.getAs("Firm Ben", BLOCKED), "$[0].id")).isEqualTo(block);
	}

	/** Here the block is not committed yet when the request arrives, so the request has to wait for it. */
	@Test
	void aRequestDuringABlockIsWithheld() throws Exception {
		UUID ana = this.wallet.openAccount("Block Racer");
		this.wallet.openAccount("Block Goal");
		UUID asker = this.wallet.userId("Block Racer");
		UUID blocker = this.wallet.userId("Block Goal");

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<MvcTestResult> request = this.tx.execute((status) -> {
				this.users.lock(blocker);
				Future<MvcTestResult> waiting = executor
					.submit(() -> this.wallet.askForMoney(newKey(), ana, "Block Goal", "100.00", ""));
				waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
				this.jdbc
					.sql("INSERT INTO blocked_people (id, blocker_id, blocked_id, created_at) VALUES (?, ?, ?, now())")
					.params(UUID.randomUUID(), blocker, asker)
					.update();
				return waiting;
			});

			assertThat(request.get()).hasStatus(HttpStatus.CREATED);
		}
		assertThat(idsOf("Block Goal", "toYou")).isEmpty();
	}

	@Test
	void requestsAndABlockAtOnceLeaveNothingOpenForTheBlocker() {
		UUID ana = this.wallet.openAccount("Block Storm");
		this.wallet.openAccount("Block Shelter");
		String request = ask(ana, "Block Shelter", "1.00", "");

		List<Integer> statuses = IntStream.range(0, 5)
			.parallel()
			.mapToObj((i) -> (i == 2) ? block("Block Shelter", request)
					: this.wallet.askForMoney(newKey(), ana, "Block Shelter", "1.00", ""))
			.map((result) -> result.getResponse().getStatus())
			.toList();

		assertThat(statuses).containsExactly(201, 201, 204, 201, 201);
		assertThat(idsOf("Block Shelter", "toYou")).isEmpty();
	}

	/**
	 * A payment locks the accounts, then the payer. If a request, which locks the payer first, then waited
	 * for the account of the person who asks, the two would wait for each other.
	 */
	@Test
	void askingDoesNotWaitForAPaymentToTheSameAccount() throws Exception {
		UUID ana = this.wallet.openAccount("Block Payee");
		this.wallet.openAccount("Block Payer");

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			MvcTestResult asked = this.tx.execute((status) -> {
				this.accounts.findAllForUpdate(List.of(ana));
				Future<MvcTestResult> request = executor
					.submit(() -> this.wallet.askForMoney(newKey(), ana, "Block Payer", "1.00", ""));
				return getWithin(request, Duration.ofSeconds(4));
			});

			assertThat(asked).hasStatus(HttpStatus.CREATED);
		}
	}

	/** Sends a second change that finds the request open, and then waits until the first one is committed. */
	private MvcTestResult whileClosing(String requestId, String outcome, Callable<MvcTestResult> second)
			throws Exception {
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<MvcTestResult> result = this.tx.execute((status) -> {
				this.jdbc.sql("UPDATE money_requests SET status = ?, closed_at = now() WHERE id = ?::uuid")
					.params(outcome, requestId)
					.update();
				Future<MvcTestResult> waiting = executor.submit(second);
				waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
				return waiting;
			});
			return result.get();
		}
	}

	private MvcTestResult decline(String person, String requestId) {
		return this.wallet.postWithToken(this.wallet.tokenOf(person), REQUESTS + "/" + requestId + "/decline", "{}");
	}

	private MvcTestResult cancel(String person, String requestId) {
		return this.wallet.deleteWithToken(this.wallet.tokenOf(person), REQUESTS + "/" + requestId);
	}

	private MvcTestResult block(String person, String requestId) {
		return this.wallet.postWithToken(this.wallet.tokenOf(person), REQUESTS + "/" + requestId + "/block", "{}");
	}

	private MvcTestResult unblock(String person, String blockId) {
		return this.wallet.deleteWithToken(this.wallet.tokenOf(person), BLOCKED + "/" + blockId);
	}

	private static MvcTestResult getWithin(Future<MvcTestResult> result, Duration time) {
		try {
			return result.get(time.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private List<String> idsOf(String person, String list) {
		return JsonPath.read(body(this.wallet.getAs(person, REQUESTS)), "$." + list + "[*].id");
	}

	/** What became of the requests by this person, newest first. */
	private List<String> statusesOf(String person) {
		return JsonPath.read(body(this.wallet.getAs(person, REQUESTS)), "$.byYou[*].status");
	}

	private static Set<String> fieldsOf(MvcTestResult result, String path) {
		return JsonPath.<Map<String, Object>>read(body(result), path).keySet();
	}

	private String ask(UUID accountId, String payer, String amount, String note) {
		return read(this.wallet.askForMoney(newKey(), accountId, payer, amount, note), "$.id");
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
