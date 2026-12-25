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
			checkMobileNumber(agent.mobileNumber());
		}
		this.users = users;
		this.agent = agent;
	}

	/** The same rule as for a registration. The message leaves out the value, because logs are not secret. */
	private static void checkMobileNumber(String mobileNumber) {
		if (!mobileNumber.matches(User.PH_MOBILE_NUMBER)) {
			throw new IllegalStateException(
					"wallet.agent.mobile-number must be a Philippine mobile number, such as +639171234567");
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
