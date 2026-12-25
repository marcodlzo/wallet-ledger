package com.example.wallet.user;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Creates the cash-in agent from configuration at startup. Nobody can become an agent
 * through the API. Without this configuration there is no agent, and no cash-ins.
 */
@Component
@EnableConfigurationProperties(AgentSetup.AgentProperties.class)
class AgentSetup implements ApplicationRunner {

	private final UserService users;

	private final AgentProperties agent;

	AgentSetup(UserService users, AgentProperties agent) {
		if (agent.isConfigured()) {
			check(agent);
		}
		this.users = users;
		this.agent = agent;
	}

	/** The same rules as for a registration. The messages leave out the values, because logs are not secret. */
	private static void check(AgentProperties agent) {
		if (!agent.mobileNumber().matches(User.PH_MOBILE_NUMBER)) {
			throw new IllegalStateException(
					"wallet.agent.mobile-number must be a Philippine mobile number, such as +639171234567");
		}
		int length = (agent.password() != null) ? agent.password().length() : 0;
		if (length < User.MIN_PASSWORD_LENGTH || length > User.MAX_PASSWORD_LENGTH) {
			throw new IllegalStateException("wallet.agent.password must have %d to %d characters"
				.formatted(User.MIN_PASSWORD_LENGTH, User.MAX_PASSWORD_LENGTH));
		}
	}

	@Override
	public void run(ApplicationArguments args) {
		if (this.agent.isConfigured()) {
			this.users.ensureAgentExists(this.agent.mobileNumber(), this.agent.password());
		}
	}

	@ConfigurationProperties("wallet.agent")
	record AgentProperties(String mobileNumber, String password) {

		boolean isConfigured() {
			return this.mobileNumber != null && !this.mobileNumber.isBlank();
		}

	}

}
