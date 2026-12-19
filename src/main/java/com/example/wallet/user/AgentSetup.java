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
		this.users = users;
		this.agent = agent;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (this.agent.mobileNumber() != null) {
			this.users.ensureAgentExists(this.agent.mobileNumber(), this.agent.password());
		}
	}

	@ConfigurationProperties("wallet.agent")
	record AgentProperties(String mobileNumber, String password) {
	}

}
