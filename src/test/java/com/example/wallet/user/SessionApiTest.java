package com.example.wallet.user;

import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class SessionApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	SessionService sessions;

	@Autowired
	JdbcClient jdbc;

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
	void aStolenTokenCannotBeUsedToGuessThePassword() {
		String stolenToken = logIn();
		for (int i = 0; i < 5; i++) {
			changePassword(stolenToken, "wrong-guess-" + i, "a-brand-new-password");
		}

		assertThat(changePassword(stolenToken, PASSWORD, "a-brand-new-password"))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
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

	private MvcTestResult changePassword(String token, String currentPassword, String newPassword) {
		return this.wallet.postWithToken(token, "/api/me/password",
				"{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(currentPassword, newPassword));
	}

	private String logIn() {
		return read(this.wallet.login(this.mobileNumber, PASSWORD), "$.accessToken");
	}

}
