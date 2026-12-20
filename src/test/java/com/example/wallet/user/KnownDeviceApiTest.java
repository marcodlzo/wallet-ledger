package com.example.wallet.user;

import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.security.Sha256;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** A device that logged in before has its own attempts, so strangers can't lock its owner out. */
@IntegrationTest
class KnownDeviceApiTest {

	private static final String WRONG_PASSWORD = "not-the-password";

	@Autowired
	WalletApi wallet;

	@Autowired
	KnownDeviceService devices;

	@Autowired
	JdbcClient jdbc;

	String mobileNumber = newMobileNumber();

	@BeforeEach
	void register() {
		this.wallet.register(this.mobileNumber, "Dina Santos", PASSWORD);
	}

	@Test
	void aStrangerCannotLockTheOwnerOutOfTheirOwnPhone() {
		String phone = deviceTokenOf(logIn());

		lockStrangersOut();

		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, phone)).hasStatusOk();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void aStolenDeviceTokenGivesOnlyFiveAttempts() {
		String stolen = deviceTokenOf(logIn());
		for (int i = 0; i < 5; i++) {
			assertThat(this.wallet.login(this.mobileNumber, WRONG_PASSWORD, stolen))
				.hasStatus(HttpStatus.UNAUTHORIZED);
		}

		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, stolen)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatusOk();
	}

	@Test
	void inventedDeviceTokensGiveNoExtraAttempts() {
		for (int i = 0; i < 5; i++) {
			assertThat(this.wallet.login(this.mobileNumber, WRONG_PASSWORD, "invented-" + i))
				.hasStatus(HttpStatus.UNAUTHORIZED);
		}

		assertThat(this.wallet.login(this.mobileNumber, WRONG_PASSWORD, "invented-5"))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void theDeviceTokenOfAnotherUserGivesNoExtraAttempts() {
		String strangersNumber = newMobileNumber();
		this.wallet.register(strangersNumber, "Some Stranger", PASSWORD);
		String strangersDevice = deviceTokenOf(this.wallet.login(strangersNumber, PASSWORD));

		lockStrangersOut();

		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, strangersDevice))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void aLoginOfTheOwnerGivesStrangersNoNewAttempts() {
		String phone = deviceTokenOf(logIn());
		for (int i = 0; i < 4; i++) {
			this.wallet.login(this.mobileNumber, WRONG_PASSWORD);
		}

		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, phone)).hasStatusOk();

		assertThat(this.wallet.login(this.mobileNumber, WRONG_PASSWORD)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.login(this.mobileNumber, WRONG_PASSWORD)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void aDeviceTokenDoesNotRevealWhetherANumberExists() {
		MvcTestResult wrongPassword = this.wallet.login(this.mobileNumber, WRONG_PASSWORD, "invented");
		MvcTestResult unknownNumber = this.wallet.login(newMobileNumber(), WRONG_PASSWORD, "invented");

		assertThat(wrongPassword).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(unknownNumber).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(body(wrongPassword)).isNotEmpty().isEqualTo(body(unknownNumber));
	}

	@Test
	void aDeviceKeepsItsToken() {
		String phone = deviceTokenOf(logIn());

		assertThat(deviceTokenOf(this.wallet.login(this.mobileNumber, PASSWORD, phone))).isEqualTo(phone);
		assertThat(deviceTokenOf(this.wallet.login(this.mobileNumber, PASSWORD, "invented"))).isNotIn(phone, "invented");
	}

	@Test
	void peopleWhoShareADeviceAreBothKnownOnIt() {
		String otherNumber = newMobileNumber();
		this.wallet.register(otherNumber, "Ben Santos", PASSWORD);
		String dina = deviceTokenOf(logIn());
		String ben = deviceTokenOf(this.wallet.login(otherNumber, PASSWORD, dina));

		assertThat(deviceTokenOf(this.wallet.login(this.mobileNumber, PASSWORD, ben, dina))).isEqualTo(dina);
		assertThat(deviceTokenOf(this.wallet.login(otherNumber, PASSWORD, ben, dina))).isEqualTo(ben);
	}

	@Test
	void loggingOutKeepsTheDeviceKnown() {
		MvcTestResult phone = logIn();

		this.wallet.postWithToken(accessTokenOf(phone), "/api/logout", "");

		lockStrangersOut();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, deviceTokenOf(phone))).hasStatusOk();
	}

	@Test
	void loggingOutALostPhoneAlsoForgetsIt() {
		MvcTestResult lostPhone = logIn();
		MvcTestResult laptop = logIn();

		closeOtherLogin(laptop);

		lockStrangersOut();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, deviceTokenOf(lostPhone)))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, deviceTokenOf(laptop))).hasStatusOk();
	}

	@Test
	void closingAnOlderLoginOfThisDeviceKeepsItKnown() {
		String phone = deviceTokenOf(logIn());
		MvcTestResult secondTab = this.wallet.login(this.mobileNumber, PASSWORD, phone);

		closeOtherLogin(secondTab);

		lockStrangersOut();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, phone)).hasStatusOk();
	}

	@Test
	void nobodyCanForgetTheDeviceOfSomeoneElse() {
		MvcTestResult phone = logIn();
		String session = read(this.wallet.getWithToken(accessTokenOf(phone), "/api/sessions"), "$[0].id");

		this.wallet.deleteWithToken(this.wallet.tokenOf("Ana"), "/api/sessions/" + session);

		lockStrangersOut();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, deviceTokenOf(phone))).hasStatusOk();
	}

	@Test
	void changingThePasswordForgetsAllOtherDevices() {
		String thief = deviceTokenOf(logIn());
		MvcTestResult phone = logIn();
		String newPassword = "a-brand-new-password";

		assertThat(this.wallet.postWithToken(accessTokenOf(phone), "/api/me/password",
				"{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(PASSWORD, newPassword)))
			.hasStatus(HttpStatus.NO_CONTENT);

		lockStrangersOut();
		assertThat(this.wallet.login(this.mobileNumber, newPassword, thief)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.login(this.mobileNumber, newPassword, deviceTokenOf(phone))).hasStatusOk();
	}

	@Test
	void acceptsOnlyAFewTokensOfNormalLength() {
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, "1", "2", "3", "4", "5", "6"))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, "x".repeat(101))).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void storesOnlyAHashOfTheToken() {
		MvcTestResult login = logIn();
		UUID userId = UUID.fromString(read(this.wallet.getWithToken(accessTokenOf(login), "/api/me"), "$.id"));

		List<String> stored = this.jdbc.sql("SELECT token_hash FROM known_devices WHERE user_id = ?")
			.param(userId)
			.query(String.class)
			.list();

		assertThat(stored).hasSize(1).first().asString().hasSize(64).isNotEqualTo(deviceTokenOf(login));
	}

	/** Uses the first login to log out the only other one. */
	private void closeOtherLogin(MvcTestResult login) {
		List<String> others = JsonPath.read(body(this.wallet.getWithToken(accessTokenOf(login), "/api/sessions")),
				"$[?(@.current == false)].id");
		assertThat(others).hasSize(1);
		assertThat(this.wallet.deleteWithToken(accessTokenOf(login), "/api/sessions/" + others.getFirst()))
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void theNightlyCleanupForgetsOnlyDevicesThatWereNotUsedForLong() {
		String old = deviceTokenOf(logIn());
		String recent = deviceTokenOf(logIn());
		lastUsed(old, 91);
		lastUsed(recent, 89);

		this.devices.forgetUnused();

		lockStrangersOut();
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, old)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD, recent)).hasStatusOk();
	}

	private void lastUsed(String deviceToken, int daysAgo) {
		this.jdbc.sql("UPDATE known_devices SET last_used_at = now() - ? * interval '1 day' WHERE token_hash = ?")
			.param(daysAgo)
			.param(Sha256.hex(deviceToken))
			.update();
	}

	private void lockStrangersOut() {
		for (int i = 0; i < 5; i++) {
			this.wallet.login(this.mobileNumber, WRONG_PASSWORD);
		}
		assertThat(this.wallet.login(this.mobileNumber, PASSWORD)).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	private MvcTestResult logIn() {
		return this.wallet.login(this.mobileNumber, PASSWORD);
	}

	private static String accessTokenOf(MvcTestResult login) {
		return read(login, "$.accessToken");
	}

	private static String deviceTokenOf(MvcTestResult login) {
		return read(login, "$.deviceToken");
	}

}
