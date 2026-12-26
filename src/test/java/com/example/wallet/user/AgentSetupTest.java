package com.example.wallet.user;

import static com.example.wallet.DatabaseLocks.waitUntilSomeoneIsBlockedByThisTransaction;
import static com.example.wallet.WalletApi.newMobileNumber;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.user.AgentSetup.AgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/** What happens at startup with the configured agent. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AgentSetupTest {

	private static final String PASSWORD = "configured-password";

	@Autowired
	UserService users;

	@Autowired
	UserRepository userRows;

	@Autowired
	PasswordEncoder passwordEncoder;

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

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

	/** Two servers can start on an empty database at the same time. Both look for the agent before one is created. */
	@Test
	@Timeout(60)
	void startsWhileAnotherServerCreatesTheAgent(CapturedOutput output) {
		String mobileNumber = newMobileNumber();

		CompletableFuture<Void> start = startWhileSomeoneRegisters(mobileNumber, Role.AGENT);

		assertThat(start).succeedsWithin(Duration.ofSeconds(20));
		assertThat(output).doesNotContain("wallet.agent.password");
		assertThat(this.wallet.login(mobileNumber, PASSWORD)).hasStatusOk();
	}

	@Test
	@Timeout(60)
	void refusesTheNumberOfSomeoneWhoRegistersDuringTheStart() {
		CompletableFuture<Void> start = startWhileSomeoneRegisters(newMobileNumber(), Role.USER);

		assertThat(start).failsWithin(Duration.ofSeconds(20))
			.withThrowableOfType(ExecutionException.class)
			.havingCause()
			.isInstanceOf(IllegalStateException.class)
			.withMessageContaining("belongs to a normal user");
	}

	/** The start finds no user, and then waits because the number is being taken. */
	private CompletableFuture<Void> startWhileSomeoneRegisters(String mobileNumber, Role role) {
		return this.transaction.execute((status) -> {
			this.userRows.saveAndFlush(
					new User(mobileNumber, "Someone Else", this.passwordEncoder.encode(PASSWORD), role));
			CompletableFuture<Void> start = CompletableFuture.runAsync(() -> start(mobileNumber, PASSWORD));
			waitUntilSomeoneIsBlockedByThisTransaction(this.jdbc);
			return start;
		});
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
