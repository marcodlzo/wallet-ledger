package com.example.wallet.cashout;

import static com.example.wallet.DatabaseLocks.waitUntilSomeoneIsBlockedByThisTransaction;
import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.user.UserService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class CashOutApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	CashOutService cashOuts;

	@Autowired
	CashOutCodeRepository codes;

	@Autowired
	UserService users;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

	@Test
	void theAgentPaysOutCashForTheCodeOfTheCustomer() {
		UUID account = this.wallet.openAccountWith("Payout Ana", "1000.00");
		String code = newCode("Payout Ana", account, "400.00");

		MvcTestResult cashOut = this.wallet.cashOut(newKey(), "Payout Ana", code);

		assertThat(code).matches("\\d{6}");
		assertThat(cashOut).hasStatus(HttpStatus.CREATED);
		assertThat(read(cashOut, "$.customer")).isEqualTo("Pa••• A.");
		assertThat(read(cashOut, "$.amount")).isEqualTo("400.00");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("600.00");
		assertThat(read(this.wallet.getAs("Payout Ana", "/api/accounts/" + account + "/entries"), "$.items[0].type"))
			.isEqualTo("CASH_OUT");
	}

	@Test
	void aCodeWorksOnceButTheSameRequestCanBeRetried() {
		UUID account = this.wallet.openAccountWith("Payout Once", "1000.00");
		String code = newCode("Payout Once", account, "400.00");
		String key = newKey();
		MvcTestResult first = this.wallet.cashOut(key, "Payout Once", code);

		MvcTestResult retry = this.wallet.cashOut(key, "Payout Once", code);
		MvcTestResult again = this.wallet.cashOut(newKey(), "Payout Once", code);

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(read(first, "$.transactionId"));
		assertThat(again).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("600.00");
	}

	/** Two codes can be for the same amount. The reply to the second must not be the receipt of the first. */
	@Test
	void oneKeyCannotPayOutTwoCodes() {
		UUID account = this.wallet.openAccountWith("Payout Twice", "1000.00");
		String key = newKey();
		this.wallet.cashOut(key, "Payout Twice", newCode("Payout Twice", account, "100.00"));
		String second = newCode("Payout Twice", account, "100.00");

		MvcTestResult reused = this.wallet.cashOut(key, "Payout Twice", second);

		assertThat(reused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(reused, "$.title")).isEqualTo("Idempotency key reused");
		assertThat(this.wallet.cashOut(newKey(), "Payout Twice", second)).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("800.00");
	}

	@Test
	void aCashOutStoredWithoutItsCodeCanBeRetriedButNotWithANewCode() {
		UUID account = this.wallet.openAccountWith("Payout Upgrade", "1000.00");
		String key = newKey();
		String code = newCode("Payout Upgrade", account, "100.00");
		UUID old = insertCashOutWithoutItsCode(key, "Payout Upgrade", account);

		MvcTestResult retry = this.wallet.cashOut(key, "Payout Upgrade", code);
		MvcTestResult reused = this.wallet.cashOut(key, "Payout Upgrade", newCode("Payout Upgrade", account, "100.00"));

		assertThat(retry).hasStatus(HttpStatus.CREATED);
		assertThat(read(retry, "$.transactionId")).isEqualTo(old.toString());
		assertThat(reused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(reused, "$.title")).isEqualTo("Idempotency key reused");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("900.00");
	}

	@Test
	void parallelRequestsPayOutOneCodeOnce() {
		UUID account = this.wallet.openAccountWith("Payout Parallel", "1000.00");
		String code = newCode("Payout Parallel", account, "100.00");
		AtomicInteger paid = new AtomicInteger();

		// Not more than the limit for wrong codes, which would also stop them.
		IntStream.range(0, 5).parallel().forEach((i) -> {
			if (this.wallet.cashOut(newKey(), "Payout Parallel", code).getResponse().getStatus() == 201) {
				paid.incrementAndGet();
			}
		});

		assertThat(paid).hasValue(1);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("900.00");
	}

	@Test
	void aNewCodeReplacesTheOldOne() {
		UUID account = this.wallet.openAccountWith("Payout Again", "1000.00");
		String old = newCode("Payout Again", account, "900.00");
		String current = newCode("Payout Again", account, "100.00");

		assertThat(this.wallet.cashOut(newKey(), "Payout Again", old)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.cashOut(newKey(), "Payout Again", current)).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("900.00");
	}

	@Test
	void parallelRequestsForACodeLeaveOneThatWorks() {
		UUID account = this.wallet.openAccountWith("Payout Hasty", "1000.00");

		// Not more than the limit for wrong codes, so that each of them can be tried.
		List<String> codes = IntStream.range(0, 5)
			.parallel()
			.mapToObj((i) -> newCode("Payout Hasty", account, "100.00"))
			.toList();

		codes.forEach((code) -> this.wallet.cashOut(newKey(), "Payout Hasty", code));
		assertThat(this.wallet.balanceOf(account)).isEqualTo("900.00");
	}

	@Test
	void aCancelledCodeIsRefused() {
		UUID account = this.wallet.openAccountWith("Payout Regret", "1000.00");
		UUID other = this.wallet.openAccountWith("Payout Bystander", "1000.00");
		String code = newCode("Payout Regret", account, "100.00");
		String codeOfOther = newCode("Payout Bystander", other, "100.00");

		assertThat(this.wallet.deleteWithToken(this.wallet.tokenOf("Payout Regret"), "/api/cash-out-codes"))
			.hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.cashOut(newKey(), "Payout Regret", code)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.cashOut(newKey(), "Payout Bystander", codeOfOther)).hasStatus(HttpStatus.CREATED);
	}

	/** Someone with a stolen login could otherwise still collect the cash after the owner locked them out. */
	@Test
	void changingThePasswordEndsTheCodesOfOtherLogins() {
		UUID account = this.wallet.openAccountWith("Payout Robbed", "1000.00");
		UUID other = this.wallet.openAccountWith("Payout Bystander", "1000.00");
		String code = newCode("Payout Robbed", account, "100.00");
		String codeOfOther = newCode("Payout Bystander", other, "100.00");

		assertThat(changePassword(logInAgain("Payout Robbed"), PASSWORD)).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.cashOut(newKey(), "Payout Robbed", code)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(balanceInDatabase(account)).isEqualTo(100_000);
		assertThat(this.wallet.cashOut(newKey(), "Payout Bystander", codeOfOther)).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void aRefusedPasswordChangeKeepsTheCode() {
		UUID account = this.wallet.openAccountWith("Payout Typo", "1000.00");
		String code = newCode("Payout Typo", account, "100.00");

		assertThat(changePassword(this.wallet.tokenOf("Payout Typo"), "not-the-password"))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

		assertThat(this.wallet.cashOut(newKey(), "Payout Typo", code)).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void loggingOutADeviceEndsTheOpenCode() {
		UUID account = this.wallet.openAccountWith("Payout Stolen", "1000.00");
		UUID other = this.wallet.openAccountWith("Payout Bystander", "1000.00");
		String code = newCode("Payout Stolen", account, "100.00");
		String codeOfOther = newCode("Payout Bystander", other, "100.00");
		String owner = logInAgain("Payout Stolen");

		assertThat(this.wallet.deleteWithToken(owner, "/api/sessions/" + firstSessionOf(owner)))
			.hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.cashOut(newKey(), "Payout Stolen", code)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(balanceInDatabase(account)).isEqualTo(100_000);
		assertThat(this.wallet.cashOut(newKey(), "Payout Bystander", codeOfOther)).hasStatus(HttpStatus.CREATED);
	}

	/** If the code ended later or on its own, a failure in between would leave a thief with a login or with the cash. */
	@Test
	void loggingOutADeviceAndEndingItsCodeAreOneTransaction() {
		UUID account = this.wallet.openAccountWith("Payout Together", "1000.00");
		newCode("Payout Together", account, "100.00");
		String stolen = this.wallet.tokenOf("Payout Together");
		String owner = logInAgain("Payout Together");
		String session = firstSessionOf(owner);

		this.transaction.executeWithoutResult((status) -> {
			assertThat(this.wallet.deleteWithToken(owner, "/api/sessions/" + session))
				.hasStatus(HttpStatus.NO_CONTENT);
			assertThat(this.wallet.getWithToken(owner, "/api/cash-out-codes")).hasStatus(HttpStatus.NO_CONTENT);
			status.setRollbackOnly();
		});

		assertThat(this.wallet.getWithToken(owner, "/api/cash-out-codes")).hasStatusOk();
		assertThat(this.wallet.getWithToken(stolen, "/api/me")).hasStatusOk();
	}

	/** Stops the change at the code. Nobody may see the new password or the ended logins before the code has ended too. */
	@Test
	@Timeout(60)
	void aPasswordChangeIsNotSavedBeforeTheCodeEnds() throws Exception {
		UUID account = this.wallet.openAccountWith("Payout Atomic", "1000.00");
		newCode("Payout Atomic", account, "100.00");
		String stolen = this.wallet.tokenOf("Payout Atomic");
		String owner = logInAgain("Payout Atomic");

		CompletableFuture<MvcTestResult> change = this.transaction.execute((status) -> {
			this.jdbc.sql("SELECT 1 FROM cash_out_codes WHERE account_id = ? FOR UPDATE")
				.param(account)
				.query()
				.singleValue();
			CompletableFuture<MvcTestResult> started = CompletableFuture
				.supplyAsync(() -> changePassword(owner, PASSWORD));
			waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
			assertThat(this.wallet.getWithToken(stolen, "/api/me")).hasStatusOk();
			return started;
		});

		assertThat(change.get()).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(this.wallet.getWithToken(stolen, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(owner, "/api/cash-out-codes")).hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void closingNoSessionOfYourOwnKeepsAllCodes() {
		UUID account = this.wallet.openAccountWith("Payout Calm", "1000.00");
		UUID other = this.wallet.openAccountWith("Payout Bystander", "1000.00");
		String code = newCode("Payout Calm", account, "100.00");
		String codeOfOther = newCode("Payout Bystander", other, "100.00");
		String token = this.wallet.tokenOf("Payout Calm");
		String sessionOfOther = firstSessionOf(this.wallet.tokenOf("Payout Bystander"));

		this.wallet.deleteWithToken(token, "/api/sessions/" + UUID.randomUUID());
		this.wallet.deleteWithToken(token, "/api/sessions/" + sessionOfOther);

		assertThat(this.wallet.cashOut(newKey(), "Payout Calm", code)).hasStatus(HttpStatus.CREATED);
		assertThat(this.wallet.cashOut(newKey(), "Payout Bystander", codeOfOther)).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void anOrdinaryLogoutKeepsTheCode() {
		UUID account = this.wallet.openAccountWith("Payout Leaving", "1000.00");
		String code = newCode("Payout Leaving", account, "100.00");

		assertThat(this.wallet.postWithToken(this.wallet.tokenOf("Payout Leaving"), "/api/logout", ""))
			.hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.cashOut(newKey(), "Payout Leaving", code)).hasStatus(HttpStatus.CREATED);
	}

	/** Plays the part of a cash-out, step by step, while the customer logs out the device that made the code. */
	@Test
	@Timeout(60)
	void loggingOutADeviceDuringTheCashOutDoesNotDeadlock() throws Exception {
		UUID account = this.wallet.openAccountWith("Payout Rushed", "1000.00");
		UUID customer = this.wallet.userId("Payout Rushed");
		MvcTestResult code = this.wallet.cashOutCodeAs("Payout Rushed", account, "100.00");
		String owner = logInAgain("Payout Rushed");
		String session = firstSessionOf(owner);

		CompletableFuture<MvcTestResult> close = this.transaction.execute((status) -> {
			this.users.lock(customer);
			CompletableFuture<MvcTestResult> started = CompletableFuture
				.supplyAsync(() -> this.wallet.deleteWithToken(owner, "/api/sessions/" + session));
			waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
			assertThat(this.codes.use(UUID.fromString(read(code, "$.id")), Instant.now())).isEqualTo(1);
			return started;
		});

		assertThat(close.get()).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(read(this.wallet.getWithToken(owner, "/api/cash-out-codes/" + read(code, "$.id")), "$.status"))
			.isEqualTo("USED");
	}

	/** The request passed the check of its token, and then waits while that login is ended. */
	@Test
	@Timeout(60)
	void aRequestThatWaitsWhileItsLoginEndsGetsNoCode() throws Exception {
		UUID account = this.wallet.openAccountWith("Payout Waiting", "1000.00");
		UUID customer = this.wallet.userId("Payout Waiting");
		String owner = logInAgain("Payout Waiting");
		String session = firstSessionOf(owner);

		CompletableFuture<MvcTestResult> request = this.transaction.execute((status) -> {
			this.users.lock(customer);
			CompletableFuture<MvcTestResult> started = CompletableFuture
				.supplyAsync(() -> this.wallet.cashOutCodeAs("Payout Waiting", account, "100.00"));
			waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
			assertThat(this.wallet.deleteWithToken(owner, "/api/sessions/" + session))
				.hasStatus(HttpStatus.NO_CONTENT);
			return started;
		});

		assertThat(request.get()).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.jdbc.sql("SELECT count(*) FROM cash_out_codes WHERE account_id = ?")
			.param(account)
			.query(Long.class)
			.single()).isZero();
	}

	@Test
	void theCustomerSeesWhatHappenedToTheirCode() {
		UUID account = this.wallet.openAccountWith("Payout Watcher", "1000.00");
		MvcTestResult used = this.wallet.cashOutCodeAs("Payout Watcher", account, "100.00");
		assertThat(statusOf(used)).isEqualTo("OPEN");

		this.wallet.cashOut(newKey(), "Payout Watcher", read(used, "$.code"));
		MvcTestResult late = this.wallet.cashOutCodeAs("Payout Watcher", account, "100.00");
		expire(account, "1 minute");

		assertThat(statusOf(used)).isEqualTo("USED");
		assertThat(statusOf(late)).isEqualTo("EXPIRED");
		assertThat(this.wallet.getAs("Payout Other", "/api/cash-out-codes/" + read(used, "$.id")))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void theCustomerFindsTheirOpenCodeWithoutItsDigits() {
		UUID account = this.wallet.openAccountWith("Payout Finder", "1000.00");
		newCode("Payout Finder", account, "300.00");
		MvcTestResult current = this.wallet.cashOutCodeAs("Payout Finder", account, "400.00");

		MvcTestResult open = openCodeOf("Payout Finder");

		assertThat(open).hasStatusOk();
		assertThat(JsonPath.<Map<String, Object>>read(body(open), "$")).containsOnly(
				entry("id", read(current, "$.id")), entry("amount", "400.00"),
				entry("expiresAt", read(current, "$.expiresAt")));
	}

	@Test
	void aCodeThatNoLongerWorksIsNotOpen() {
		UUID account = this.wallet.openAccountWith("Payout Closer", "1000.00");
		assertThat(openCodeOf("Payout Closer")).hasStatus(HttpStatus.NO_CONTENT);

		String used = newCode("Payout Closer", account, "100.00");
		assertThat(this.wallet.cashOut(newKey(), "Payout Closer", used)).hasStatus(HttpStatus.CREATED);
		assertThat(openCodeOf("Payout Closer")).hasStatus(HttpStatus.NO_CONTENT);

		newCode("Payout Closer", account, "100.00");
		this.wallet.deleteWithToken(this.wallet.tokenOf("Payout Closer"), "/api/cash-out-codes");
		assertThat(openCodeOf("Payout Closer")).hasStatus(HttpStatus.NO_CONTENT);

		newCode("Payout Closer", account, "100.00");
		assertThat(openCodeOf("Payout Closer")).hasStatusOk();
		expire(account, "1 minute");
		assertThat(openCodeOf("Payout Closer")).hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void nobodySeesTheOpenCodeOfAnotherCustomer() {
		UUID account = this.wallet.openAccountWith("Payout Hidden", "1000.00");
		newCode("Payout Hidden", account, "100.00");

		assertThat(openCodeOf("Payout Curious")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(this.wallet.getAsAgent("/api/cash-out-codes")).hasStatus(HttpStatus.NO_CONTENT);
	}

	/** The code still works after a logout, so the owner has to be able to find and cancel it. */
	@Test
	void theOwnerFindsTheCodeOfALoginThatLoggedOut() {
		UUID account = this.wallet.openAccountWith("Payout Uneasy", "1000.00");
		String owner = logInAgain("Payout Uneasy");
		MvcTestResult code = this.wallet.cashOutCodeAs("Payout Uneasy", account, "100.00");
		this.wallet.postWithToken(this.wallet.tokenOf("Payout Uneasy"), "/api/logout", "");

		MvcTestResult open = this.wallet.getWithToken(owner, "/api/cash-out-codes");

		assertThat(open).hasStatusOk();
		assertThat(read(open, "$.id")).isEqualTo(read(code, "$.id"));
	}

	/** Plays the part of a request for a new code, step by step, while the agent pays out the old one. */
	@Test
	@Timeout(60)
	void askingForANewCodeDuringTheCashOutDoesNotDeadlock() throws Exception {
		UUID account = this.wallet.openAccountWith("Payout Hurry", "1000.00");
		UUID customer = this.wallet.userId("Payout Hurry");
		String code = newCode("Payout Hurry", account, "100.00");

		CompletableFuture<MvcTestResult> cashOut = this.transaction.execute((status) -> {
			this.users.lock(customer);
			CompletableFuture<MvcTestResult> started = CompletableFuture
				.supplyAsync(() -> this.wallet.cashOut(newKey(), "Payout Hurry", code));
			waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
			this.codes.expireAllOf(customer, Instant.now());
			return started;
		});

		assertThat(cashOut.get()).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("1000.00");
	}

	@Test
	void askingForCodesIsLimited() {
		UUID account = this.wallet.openAccountWith("Payout Eager", "1000.00");
		for (int i = 0; i < 10; i++) {
			assertThat(this.wallet.cashOutCodeAs("Payout Eager", account, "100.00")).hasStatus(HttpStatus.CREATED);
		}

		assertThat(this.wallet.cashOutCodeAs("Payout Eager", account, "100.00"))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void codesAreDeletedADayAfterTheyExpire() {
		UUID old = this.wallet.openAccountWith("Payout Old", "1000.00");
		UUID recent = this.wallet.openAccountWith("Payout Recent", "1000.00");
		newCode("Payout Old", old, "100.00");
		newCode("Payout Recent", recent, "100.00");
		expire(old, "25 hours");
		expire(recent, "23 hours");

		this.cashOuts.deleteOldCodes();

		assertThat(this.jdbc.sql("SELECT account_id FROM cash_out_codes WHERE account_id IN (?, ?)")
			.params(old, recent)
			.query(UUID.class)
			.list()).containsExactly(recent);
	}

	@Test
	void anExpiredCodeIsRefused() {
		UUID account = this.wallet.openAccountWith("Payout Late", "1000.00");
		String code = newCode("Payout Late", account, "100.00");
		// The clock of the database can be a little ahead of the one of the application.
		expire(account, "1 minute");

		MvcTestResult cashOut = this.wallet.cashOut(newKey(), "Payout Late", code);

		assertThat(cashOut).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(cashOut, "$.title")).isEqualTo("Code not accepted");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("1000.00");
	}

	@Test
	void guessingACodeIsLimited() {
		UUID account = this.wallet.openAccountWith("Payout Target", "1000.00");
		String code = newCode("Payout Target", account, "100.00");
		String wrong = code.startsWith("1") ? "200000" : "100000";

		for (int i = 0; i < 5; i++) {
			assertThat(this.wallet.cashOut(newKey(), "Payout Target", wrong))
				.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		}

		assertThat(this.wallet.cashOut(newKey(), "Payout Target", code)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("1000.00");
	}

	/** Otherwise agents who work together would have 5 guesses each. */
	@Test
	void allAgentsShareTheGuessesForACustomer() {
		UUID account = this.wallet.openAccountWith("Payout Ganged", "1000.00");
		String code = newCode("Payout Ganged", account, "100.00");
		String wrong = code.startsWith("1") ? "200000" : "100000";
		String otherAgent = agentTokenOf("Payout Other Agent");

		for (int i = 0; i < 3; i++) {
			assertThat(this.wallet.cashOut(newKey(), "Payout Ganged", wrong))
				.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		}
		for (int i = 0; i < 2; i++) {
			assertThat(this.wallet.cashOutWithToken(otherAgent, newKey(), "Payout Ganged", wrong))
				.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		}

		assertThat(this.wallet.cashOutWithToken(otherAgent, newKey(), "Payout Ganged", code))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.cashOut(newKey(), "Payout Ganged", code)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("1000.00");
	}

	/** Otherwise an agent could go on guessing forever, with an old cash-out sent again after every 4 guesses. */
	@Test
	void retryingAnOldCashOutDoesNotAllowMoreGuesses() {
		UUID account = this.wallet.openAccountWith("Payout Patient", "1000.00");
		String key = newKey();
		String old = newCode("Payout Patient", account, "100.00");
		assertThat(this.wallet.cashOut(key, "Payout Patient", old)).hasStatus(HttpStatus.CREATED);
		String code = newCode("Payout Patient", account, "200.00");
		String wrong = Stream.of("100000", "200000", "300000")
			.filter((guess) -> !guess.equals(old) && !guess.equals(code))
			.findFirst()
			.orElseThrow();

		for (int i = 0; i < 4; i++) {
			assertThat(this.wallet.cashOut(newKey(), "Payout Patient", wrong))
				.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		}
		assertThat(this.wallet.cashOut(key, "Payout Patient", old)).hasStatus(HttpStatus.CREATED);
		this.wallet.cashOut(newKey(), "Payout Patient", wrong);

		assertThat(this.wallet.cashOut(newKey(), "Payout Patient", code)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("900.00");
	}

	@Test
	void aCodeDoesNotWorkForAnotherCustomer() {
		UUID account = this.wallet.openAccountWith("Payout Owner", "1000.00");
		this.wallet.openAccountWith("Payout Other", "1000.00");
		String code = newCode("Payout Owner", account, "100.00");

		assertThat(this.wallet.cashOut(newKey(), "Payout Other", code)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
	}

	@Test
	void onlyTheOwnerCanGetACodeAndOnlyUpToTheBalance() {
		UUID account = this.wallet.openAccountWith("Payout Owner", "100.00");

		assertThat(this.wallet.cashOutCodeAs("Payout Owner", account, "100.01"))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.cashOutCodeAs("Payout Other", account, "10.00")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void moneySpentAfterGettingTheCodeIsNotPaidOut() {
		UUID account = this.wallet.openAccountWith("Payout Spender", "100.00");
		String code = newCode("Payout Spender", account, "100.00");
		this.wallet.transfer(newKey(), account, this.wallet.openAccount("Payout Other"), "1.00");

		assertThat(this.wallet.cashOut(newKey(), "Payout Spender", code)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		this.wallet.cashIn(newKey(), account, "1.00");
		// The refusal did not use up the code.
		assertThat(this.wallet.cashOut(newKey(), "Payout Spender", code)).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void cashOutsAndTransfersShareTheDailyLimit() {
		UUID account = this.wallet.openAccountWith("Payout Limit", "90000.00");
		this.wallet.transfer(newKey(), account, this.wallet.openAccount("Payout Other"), "30000.00");

		String tooMuch = newCode("Payout Limit", account, "20000.01");
		MvcTestResult refused = this.wallet.cashOut(newKey(), "Payout Limit", tooMuch);
		String rest = newCode("Payout Limit", account, "20000.00");

		assertThat(read(refused, "$.title")).isEqualTo("Daily limit reached");
		assertThat(this.wallet.cashOut(newKey(), "Payout Limit", rest)).hasStatus(HttpStatus.CREATED);
		assertThat(read(this.wallet.getAs("Payout Limit", "/api/transfer-limit"), "$.remaining")).isEqualTo("0.00");
	}

	/** How much a customer has left to spend is not the business of the agent. */
	@Test
	void theAgentDoesNotLearnHowMuchTheCustomerCanStillSpend() {
		UUID account = this.wallet.openAccountWith("Payout Private", "90000.00");
		this.wallet.transfer(newKey(), account, this.wallet.openAccount("Payout Other"), "30000.00");

		MvcTestResult refused = this.wallet.cashOut(newKey(), "Payout Private",
				newCode("Payout Private", account, "20000.01"));

		assertThat(refused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(refused, "$.title")).isEqualTo("Daily limit reached");
		assertThat(read(refused, "$.detail")).isEqualTo("This is more than the customer can still take out today");
		assertThat(body(refused)).doesNotContain("20000");
	}

	@Test
	void customersCannotPayOutCash() {
		UUID account = this.wallet.openAccountWith("Payout Owner", "100.00");
		String code = newCode("Payout Owner", account, "100.00");

		assertThat(this.wallet.cashOutWithToken(this.wallet.tokenOf("Payout Owner"), newKey(), "Payout Owner", code))
			.hasStatus(HttpStatus.FORBIDDEN);
	}

	@Test
	void theCodeIsNotStoredAsItIs() {
		UUID account = this.wallet.openAccountWith("Payout Secret", "100.00");
		String code = newCode("Payout Secret", account, "100.00");

		String row = this.jdbc.sql("SELECT row_to_json(c)::text FROM cash_out_codes c WHERE account_id = ?")
			.param(account)
			.query(String.class)
			.single();
		assertThat(row).doesNotContain("\"" + code + "\"");
	}

	/** What the application stored for a cash-out of 100 pesos before the fingerprint contained the code. */
	private UUID insertCashOutWithoutItsCode(String key, String customer, UUID accountId) {
		UUID id = UUID.randomUUID();
		String cashAccount = "00000000-0000-0000-0000-000000000001";
		// From the clock of the application, which also says when a code was created.
		OffsetDateTime now = OffsetDateTime.now();
		this.transaction.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint, customer_id, created_at)
					VALUES (?, 'CASH_OUT', 10000, ?, ?, ?, ?, ?)
					""")
				.params(id, this.wallet.agentId(), key, "CASH_OUT:" + accountId + ":" + cashAccount + ":10000",
						this.wallet.userId(customer), now)
				.update();
			this.jdbc.sql("""
					WITH changed AS (
					    UPDATE accounts SET balance = balance + CASE WHEN type = 'SYSTEM' THEN 10000 ELSE -10000 END
					    WHERE id IN (?::uuid, ?) RETURNING id, type, balance)
					INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
					SELECT ?, id, CASE WHEN type = 'SYSTEM' THEN 10000 ELSE -10000 END, balance FROM changed
					""").params(cashAccount, accountId, id).update();
			this.jdbc.sql("UPDATE cash_out_codes SET used_at = ? WHERE account_id = ?").params(now, accountId).update();
		});
		return id;
	}

	private MvcTestResult openCodeOf(String person) {
		return this.wallet.getAs(person, "/api/cash-out-codes");
	}

	private String statusOf(MvcTestResult newCode) {
		return read(this.wallet.getAs("Payout Watcher", "/api/cash-out-codes/" + read(newCode, "$.id")), "$.status");
	}

	/** Makes the person an agent. The role is in the token, so it takes a new login. */
	private String agentTokenOf(String person) {
		this.jdbc.sql("UPDATE users SET role = 'AGENT' WHERE id = ?").param(this.wallet.userId(person)).update();
		return logInAgain(person);
	}

	/** A second login of the same person, whose first one made the codes. */
	private String logInAgain(String person) {
		return read(this.wallet.login(this.wallet.mobileNumberOf(person), PASSWORD), "$.accessToken");
	}

	private String firstSessionOf(String token) {
		return read(this.wallet.getWithToken(token, "/api/sessions"), "$[-1].id");
	}

	private MvcTestResult changePassword(String token, String currentPassword) {
		return this.wallet.postWithToken(token, "/api/me/password",
				"{\"currentPassword\":\"%s\",\"newPassword\":\"a-brand-new-password\"}".formatted(currentPassword));
	}

	/** For a customer whose first login no longer works. */
	private long balanceInDatabase(UUID accountId) {
		return this.jdbc.sql("SELECT balance FROM accounts WHERE id = ?").param(accountId).query(Long.class).single();
	}

	private void expire(UUID accountId, String ago) {
		this.jdbc.sql("UPDATE cash_out_codes SET expires_at = now() - ?::interval WHERE account_id = ?")
			.params(ago, accountId)
			.update();
	}

	private String newCode(String person, UUID accountId, String amount) {
		return read(this.wallet.cashOutCodeAs(person, accountId, amount), "$.code");
	}

}
