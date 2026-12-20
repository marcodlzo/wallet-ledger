package com.example.wallet.user;

import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/** Wrong passwords are recorded in the background, so these tests wait for them. */
@IntegrationTest
class LoginActivityApiTest {

	private static final String WRONG_PASSWORD = "almost-the-password";

	@Autowired
	WalletApi wallet;

	@Autowired
	LoginActivityService activity;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

	String mobileNumber = newMobileNumber();

	@BeforeEach
	void register() {
		this.wallet.register(this.mobileNumber, "Dina Santos", PASSWORD);
	}

	@Test
	void listsLoginsAndWrongPasswordsNewestFirst() {
		this.wallet.loginWithBrowser("Old phone", this.mobileNumber, PASSWORD);
		this.wallet.loginWithBrowser("Stranger", this.mobileNumber, WRONG_PASSWORD);
		MvcTestResult login = this.wallet.loginWithBrowser("New phone", this.mobileNumber, PASSWORD);

		waitForAttempts(login, 3);

		assertThat(attempts(login, "$[*].device")).containsExactly("New phone", "Stranger", "Old phone");
		assertThat(attempts(login, "$[*].successful")).containsExactly(true, false, true);
	}

	@Test
	void saysWhetherTheDeviceWasUsedBefore() {
		MvcTestResult first = this.wallet.login(this.mobileNumber, PASSWORD);
		String phone = read(first, "$.deviceToken");

		this.wallet.login(this.mobileNumber, WRONG_PASSWORD, phone);
		this.wallet.login(this.mobileNumber, WRONG_PASSWORD, "invented");
		MvcTestResult second = this.wallet.login(this.mobileNumber, PASSWORD, phone);

		waitForAttempts(second, 4);
		assertThat(attempts(second, "$[*].knownDevice")).containsExactly(true, false, true, false);
	}

	@Test
	void usersSeeOnlyTheirOwnActivity() {
		this.wallet.loginWithBrowser("Phone of Dina", this.mobileNumber, PASSWORD);

		assertThat(body(this.wallet.getAs("Ana", "/api/login-activity"))).contains("attemptedAt")
			.doesNotContain("Phone of Dina");
	}

	@Test
	void attemptsForANumberWithoutAnAccountAreNotKept() {
		String unknownNumber = newMobileNumber();
		this.wallet.login(unknownNumber, WRONG_PASSWORD);

		this.wallet.register(unknownNumber, "New Owner", PASSWORD);

		MvcTestResult login = this.wallet.login(unknownNumber, PASSWORD);
		assertThat(attempts(login, "$[*].successful")).containsExactly(true);
	}

	@Test
	void theAnswerToAWrongPasswordDoesNotWaitForTheRecord() {
		MvcTestResult login = this.wallet.login(this.mobileNumber, PASSWORD);

		this.transaction.executeWithoutResult((status) -> {
			this.jdbc.sql("LOCK TABLE login_attempts IN EXCLUSIVE MODE").update();
			assertThat(CompletableFuture.supplyAsync(() -> this.wallet.login(this.mobileNumber, WRONG_PASSWORD)))
				.succeedsWithin(10, TimeUnit.SECONDS)
				.satisfies((answer) -> assertThat(answer).hasStatus(HttpStatus.UNAUTHORIZED));
		});

		waitForAttempts(login, 2);
	}

	@Test
	void attemptsAboveTheLimitAreNotRecorded() {
		MvcTestResult login = this.wallet.login(this.mobileNumber, PASSWORD);
		for (int i = 0; i < 12; i++) {
			this.wallet.login(this.mobileNumber, WRONG_PASSWORD);
		}

		waitForAttempts(login, 1 + 5);
	}

	@Test
	void manyWrongPasswordsCannotPushALoginOffTheList() {
		MvcTestResult login = this.wallet.loginWithBrowser("Thief", this.mobileNumber, PASSWORD);
		this.jdbc.sql("""
				INSERT INTO login_attempts (id, user_id, successful, device, known_device, attempted_at)
				SELECT gen_random_uuid(), :userId, false, 'Flood', false, now() + n * interval '1 second'
				FROM generate_series(1, 50) n
				""").param("userId", userIdOf(login)).update();

		assertThat(attempts(login, "$[*].device")).hasSize(10 + 1).last().isEqualTo("Thief");
	}

	@Test
	void theTypedPasswordIsNotStored() {
		MvcTestResult login = this.wallet.login(this.mobileNumber, PASSWORD);
		this.wallet.login(this.mobileNumber, WRONG_PASSWORD);
		waitForAttempts(login, 2);

		List<String> stored = this.jdbc.sql("SELECT a::text FROM login_attempts a WHERE user_id = ?")
			.param(userIdOf(login))
			.query(String.class)
			.list();

		assertThat(stored).hasSize(2).noneMatch((row) -> row.contains(WRONG_PASSWORD) || row.contains(PASSWORD));
	}

	@Test
	void aVeryLongBrowserNameIsCutOff() {
		MvcTestResult login = this.wallet.loginWithBrowser("x".repeat(5000), this.mobileNumber, PASSWORD);

		assertThat(attempts(login, "$[*].device")).containsExactly("x".repeat(200));
	}

	@Test
	void theNightlyCleanupDeletesOnlyOldAttempts() {
		MvcTestResult login = this.wallet.loginWithBrowser("Today", this.mobileNumber, PASSWORD);
		for (int daysAgo : List.of(29, 31)) {
			this.jdbc.sql("""
					INSERT INTO login_attempts (id, user_id, successful, device, known_device, attempted_at)
					VALUES (gen_random_uuid(), :userId, false, :device, false, now() - :days * interval '1 day')
					""")
				.param("userId", userIdOf(login))
				.param("device", daysAgo + " days ago")
				.param("days", daysAgo)
				.update();
		}

		this.activity.deleteOld();

		assertThat(attempts(login, "$[*].device")).containsExactly("Today", "29 days ago");
	}

	private void waitForAttempts(MvcTestResult login, int count) {
		await().untilAsserted(() -> assertThat(attempts(login, "$[*]")).hasSize(count));
	}

	private List<Object> attempts(MvcTestResult login, String path) {
		MvcTestResult activity = this.wallet.getWithToken(read(login, "$.accessToken"), "/api/login-activity");
		assertThat(activity).hasStatusOk();
		return JsonPath.read(body(activity), path);
	}

	private UUID userIdOf(MvcTestResult login) {
		return UUID.fromString(read(this.wallet.getWithToken(read(login, "$.accessToken"), "/api/me"), "$.id"));
	}

}
