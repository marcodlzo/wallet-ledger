package com.example.wallet.user;

import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newMobileNumber;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class UserApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Test
	void aRegisteredUserCanLogInAndCallTheApi() {
		String mobileNumber = newMobileNumber();
		assertThat(this.wallet.register(mobileNumber, "Dina Santos", PASSWORD)).hasStatus(HttpStatus.CREATED);

		MvcTestResult login = this.wallet.login(mobileNumber, PASSWORD);

		assertThat(login).hasStatusOk();
		assertThat(this.wallet.getWithToken(read(login, "$.accessToken"), "/api/accounts")).hasStatusOk();
	}

	@Test
	void rejectsAMobileNumberThatIsAlreadyRegistered() {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);

		assertThat(this.wallet.register(mobileNumber, "Someone Else", PASSWORD)).hasStatus(HttpStatus.CONFLICT);
	}

	/** PostgreSQL repeats the whole number in the detail of its error, and logs are not secret. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void aNumberThatIsAlreadyRegisteredStaysOutOfTheLog(CapturedOutput output) {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);

		this.wallet.register(mobileNumber, "Someone Else", PASSWORD);

		assertThat(output).contains("users_mobile_number_key").doesNotContain(mobileNumber);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "09171234567", "+6391712345", "+15551234567", "+639171234567 " })
	void rejectsNumbersThatAreNotPhilippineMobileNumbers(String mobileNumber) {
		assertThat(this.wallet.register(mobileNumber, "Dina Santos", PASSWORD)).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "  ", "Dina\\u0000" })
	void rejectsUnusableNames(String fullName) {
		assertThat(this.wallet.register(newMobileNumber(), fullName, PASSWORD)).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void rejectsAShortPassword() {
		assertThat(this.wallet.register(newMobileNumber(), "Dina Santos", "short")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void aFailedLoginDoesNotRevealWhetherTheNumberExists() {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);

		MvcTestResult wrongPassword = this.wallet.login(mobileNumber, "not-the-password");
		MvcTestResult unknownNumber = this.wallet.login(newMobileNumber(), PASSWORD);

		assertThat(wrongPassword).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(unknownNumber).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(body(wrongPassword)).isNotEmpty().isEqualTo(body(unknownNumber));
	}

	@Test
	void locksANumberAfterFiveWrongPasswords() {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);
		for (int i = 0; i < 5; i++) {
			assertThat(this.wallet.login(mobileNumber, "not-the-password")).hasStatus(HttpStatus.UNAUTHORIZED);
		}

		MvcTestResult locked = this.wallet.login(mobileNumber, PASSWORD);

		assertThat(locked).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(Integer.parseInt(locked.getResponse().getHeader("Retry-After"))).isBetween(890, 900);
	}

	@Test
	void aCorrectPasswordClearsEarlierMistakes() {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);

		for (int i = 0; i < 3; i++) {
			this.wallet.login(mobileNumber, "not-the-password");
			this.wallet.login(mobileNumber, "not-the-password");
			assertThat(this.wallet.login(mobileNumber, PASSWORD)).hasStatusOk();
		}
	}

	@Test
	void aUserCanReadTheirOwnProfile() {
		MvcTestResult profile = this.wallet.getAs("Ana", "/api/me");

		assertThat(profile).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				{"id": "%s", "mobileNumber": "%s", "fullName": "Ana", "role": "USER"}
				""".formatted(this.wallet.userId("Ana"), this.wallet.mobileNumberOf("Ana")));
	}

	@Test
	void storesOnlyAHashOfThePassword() {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);

		String stored = this.jdbc.sql("SELECT password_hash FROM users WHERE mobile_number = ?")
			.param(mobileNumber)
			.query(String.class)
			.single();

		assertThat(stored).doesNotContain(PASSWORD).hasSizeGreaterThan(40);
	}

}
