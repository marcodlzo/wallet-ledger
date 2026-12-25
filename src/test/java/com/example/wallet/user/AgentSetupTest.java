package com.example.wallet.user;

import static com.example.wallet.WalletApi.newMobileNumber;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.util.List;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.user.AgentSetup.AgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** What happens at startup with the configured agent. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AgentSetupTest {

	private static final String PASSWORD = "configured-password";

	@Autowired
	UserService users;

	@Autowired
	WalletApi wallet;

	@Test
	void createsAnAgentWhoCanLogIn() {
		String mobileNumber = newMobileNumber();

		start(mobileNumber, PASSWORD);

		assertThat(this.users.findByMobileNumber(mobileNumber).orElseThrow().getRole()).isEqualTo(Role.AGENT);
		assertThat(this.wallet.login(mobileNumber, PASSWORD)).hasStatusOk();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " " })
	void startsWithoutAnAgent(String mobileNumber) {
		assertThatNoException().isThrownBy(() -> start(mobileNumber, null));
	}

	@ParameterizedTest
	@ValueSource(strings = { "09171234567", "+6391712345", "+639171234567 ", "+6391712345678" })
	void refusesANumberThatNobodyCouldLogInWith(String mobileNumber) {
		assertThatIllegalStateException().isThrownBy(() -> start(mobileNumber, PASSWORD))
			.withMessageContaining("wallet.agent.mobile-number")
			.withMessageNotContaining(PASSWORD);
	}

	@Test
	void refusesAMissingPassword() {
		assertThatIllegalStateException().isThrownBy(() -> start(newMobileNumber(), null))
			.withMessageContaining("wallet.agent.password");
	}

	@ParameterizedTest
	@ValueSource(strings = { "elevenchars",
			"sixty-five-characters-are-one-more-than-the-login-page-can-accept" })
	void refusesAPasswordOfTheWrongLength(String password) {
		assertThatIllegalStateException().isThrownBy(() -> start(newMobileNumber(), password))
			.withMessageContaining("wallet.agent.password")
			.withMessageNotContaining(password);
	}

	@Test
	void refusesAPasswordThatIsEasyToGuess() {
		String mobileNumber = newMobileNumber();

		for (String weak : List.of("AdminAdmin123", "0" + mobileNumber.substring(3) + "!")) {
			assertThatIllegalStateException().isThrownBy(() -> start(mobileNumber, weak))
				.withMessageContaining("wallet.agent.password")
				.withMessageNotContaining(weak);
		}
		assertThat(this.users.findByMobileNumber(mobileNumber)).isEmpty();
	}

	/** The agent may have changed it through the API, so the configured one must not come back. */
	@Test
	void keepsAnotherPasswordOfTheAgentAndWarns(CapturedOutput output) {
		String mobileNumber = newMobileNumber();
		start(mobileNumber, PASSWORD);
		start(mobileNumber, PASSWORD);
		assertThat(output).doesNotContain("wallet.agent.password");

		start(mobileNumber, "another-password");

		assertThat(output).contains("WARN").contains("wallet.agent.password").doesNotContain("another-password");
		assertThat(this.wallet.login(mobileNumber, PASSWORD)).hasStatusOk();
	}

	/** The password is a secret that is only needed once, so it can be removed after the first start. */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " " })
	void startsWithoutThePasswordOfAnExistingAgent(String password, CapturedOutput output) {
		String mobileNumber = newMobileNumber();
		start(mobileNumber, PASSWORD);

		assertThatNoException().isThrownBy(() -> start(mobileNumber, password));

		assertThat(output).doesNotContain("wallet.agent.password");
		assertThat(this.wallet.login(mobileNumber, PASSWORD)).hasStatusOk();
	}

	@Test
	void startsWithAShortPasswordIfTheAgentExists(CapturedOutput output) {
		String mobileNumber = newMobileNumber();
		start(mobileNumber, PASSWORD);

		assertThatNoException().isThrownBy(() -> start(mobileNumber, "elevenchars"));

		assertThat(output).contains("WARN").contains("wallet.agent.password").doesNotContain("elevenchars");
	}

	private void start(String mobileNumber, String password) {
		new AgentSetup(this.users, new AgentProperties(mobileNumber, password)).run(null);
	}

}
