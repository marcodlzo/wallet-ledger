package com.example.wallet.user;

import static com.example.wallet.DatabaseLocks.waitUntilSomeoneIsBlockedByThisTransaction;
import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class SessionApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	SessionService sessions;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	PasswordEncoder passwordEncoder;

	String mobileNumber = newMobileNumber();

	@BeforeEach
	void register() {
		this.wallet.register(this.mobileNumber, "Dina Santos", PASSWORD);
	}

	@Test
	void aTokenStopsWorkingAfterLogout() {
		String phone = logIn();
		String laptop = logIn();

		assertThat(this.wallet.postWithToken(phone, "/api/logout", "")).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.getWithToken(phone, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(laptop, "/api/me")).hasStatusOk();
	}

	@Test
	void listsOpenSessionsNewestFirst() {
		logIn();
		String laptop = logIn();

		MvcTestResult sessions = this.wallet.getWithToken(laptop, "/api/sessions");

		assertThat(sessions).hasStatusOk().bodyJson().extractingPath("$[*].current").asArray().containsExactly(true, false);
		assertThat(read(sessions, "$[0].device")).isEqualTo("Unknown device");
	}

	@Test
	void aUserCanLogOutAnotherOfTheirDevices() {
		String lostPhone = logIn();
		String laptop = logIn();
		String lostPhoneSession = read(this.wallet.getWithToken(laptop, "/api/sessions"), "$[1].id");

		assertThat(this.wallet.deleteWithToken(laptop, "/api/sessions/" + lostPhoneSession))
			.hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.getWithToken(lostPhone, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(laptop, "/api/me")).hasStatusOk();
	}

	@Test
	void aUserCannotLogOutSomeoneElse() {
		String dina = logIn();
		String dinasSession = read(this.wallet.getWithToken(dina, "/api/sessions"), "$[0].id");

		this.wallet.deleteWithToken(this.wallet.tokenOf("Ana"), "/api/sessions/" + dinasSession);

		assertThat(this.wallet.getWithToken(dina, "/api/me")).hasStatusOk();
	}

	@Test
	void changingThePasswordLogsOutOtherDevices() {
		String stolenToken = logIn();
		String owner = logIn();

		assertThat(changePassword(owner, PASSWORD, "a-brand-new-password")).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(this.wallet.getWithToken(stolenToken, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(owner, "/api/me")).hasStatusOk();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.login(this.mobileNumber, "a-brand-new-password")).hasStatusOk();
	}

	@Test
	void changingThePasswordNeedsTheCurrentOne() {
		String token = logIn();

		assertThat(changePassword(token, "not-the-password", "a-brand-new-password"))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(changePassword(token, PASSWORD, "short")).hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatusOk();
	}

	@Test
	void theNewPasswordMustNotBeEasyToGuess() {
		String token = logIn();

		for (String weak : List.of("PasswordPassword", "0" + this.mobileNumber.substring(3) + "!")) {
			MvcTestResult refused = changePassword(token, PASSWORD, weak);
			assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
			assertThat(read(refused, "$.title")).isEqualTo("Weak password");
			assertThat(read(refused, "$.detail")).doesNotContain(weak);
		}

		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatusOk();
	}

	@Test
	void aStolenTokenCannotBeUsedToGuessThePassword() {
		String stolenToken = logIn();
		for (int i = 0; i < 5; i++) {
			changePassword(stolenToken, "wrong-guess-" + i, "a-brand-new-password");
		}

		assertThat(changePassword(stolenToken, PASSWORD, "a-brand-new-password"))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	/** Otherwise a thief who logs in at that moment would stay logged in. */
	@Test
	@Timeout(60)
	void aLoginWithTheOldPasswordFailsIfThePasswordChangesMeanwhile() throws Exception {
		MvcTestResult login = whileThePasswordChanges(() -> this.wallet.login(this.mobileNumber, PASSWORD));

		assertThat(login).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(countSessions()).isZero();
	}

	/** Otherwise a thief who also changes it would lock the owner out. */
	@Test
	@Timeout(60)
	void ofTwoPasswordChangesAtOnceOnlyTheFirstCounts() throws Exception {
		String thief = logIn();

		MvcTestResult change = whileThePasswordChanges(() -> changePassword(thief, PASSWORD, "password-of-the-thief"));

		assertThat(change).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.login(this.mobileNumber, "password-of-the-owner")).hasStatusOk();
	}

	@Test
	void theNightlyCleanupDeletesOnlyOldSessions() {
		String old = logIn();
		String open = logIn();
		String oldId = read(this.wallet.getWithToken(old, "/api/sessions"), "$[1].id");
		this.jdbc.sql("UPDATE sessions SET expires_at = now() - interval '2 days' WHERE id = ?::uuid").param(oldId).update();

		this.sessions.deleteExpired();

		assertThat(this.wallet.getWithToken(old, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(open, "/api/me")).hasStatusOk();
	}

	/** The request checks the old password, and then has to wait until the owner's change is saved. */
	private MvcTestResult whileThePasswordChanges(Supplier<MvcTestResult> request) throws Exception {
		String newHash = this.passwordEncoder.encode("password-of-the-owner");
		CompletableFuture<MvcTestResult> result = this.transaction.execute((status) -> {
			this.jdbc.sql("SELECT 1 FROM users WHERE mobile_number = ? FOR UPDATE")
				.param(this.mobileNumber)
				.query()
				.singleValue();
			CompletableFuture<MvcTestResult> started = CompletableFuture.supplyAsync(request);
			waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
			this.jdbc.sql("UPDATE users SET password_hash = ? WHERE mobile_number = ?")
				.params(newHash, this.mobileNumber)
				.update();
			return started;
		});
		return result.get();
	}

	private int countSessions() {
		return this.jdbc
			.sql("SELECT count(*) FROM sessions WHERE user_id = (SELECT id FROM users WHERE mobile_number = ?)")
			.param(this.mobileNumber)
			.query(Integer.class)
			.single();
	}

	private MvcTestResult changePassword(String token, String currentPassword, String newPassword) {
		return this.wallet.postWithToken(token, "/api/me/password",
				"{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(currentPassword, newPassword));
	}

	private String logIn() {
		return read(this.wallet.login(this.mobileNumber, PASSWORD), "$.accessToken");
	}

}
