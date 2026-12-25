package com.example.wallet;

import static com.example.wallet.WalletApi.body;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The metrics show how much business the whole wallet does, so customers must not see them. */
@IntegrationTest
class MetricsEndpointTest {

	private static final String METRICS = "/actuator/prometheus";

	@Autowired
	MockMvcTester mvc;

	@Autowired
	WalletApi wallet;

	@Test
	void theMonitoringSystemReadsTheMetrics() {
		this.wallet.openAccountWith("Metric Reader", "1.00");
		this.wallet.transfer(WalletApi.newKey(), this.wallet.openAccount("Metric Reader"),
				this.wallet.openAccount("Metric Ben"), "1.00");

		MvcTestResult result = this.wallet.getWithToken(WalletApi.METRICS_TOKEN, METRICS);

		assertThat(result).hasStatusOk();
		assertThat(body(result)).containsPattern("wallet_ledger_transactions_total\\{type=\"CASH_IN\"} [1-9]")
			.containsPattern("wallet_payments_refused_total\\{reason=\"InsufficientFunds\"} [1-9]")
			.contains("wallet_ledger_mismatches");
	}

	@Test
	void nobodyElseReadsTheMetrics() {
		assertThat(this.mvc.get().uri(METRICS)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getAs("Metric Reader", METRICS)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getAsAgent(METRICS)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(WalletApi.METRICS_TOKEN + "x", METRICS)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	/** Also covers what someone may add to management.endpoints.web.exposure.include later. */
	@Test
	void customersReachNothingElseOfTheActuator() {
		assertThat(this.wallet.getAs("Metric Reader", "/actuator")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getAs("Metric Reader", "/actuator/env")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(this.wallet.getWithToken(WalletApi.METRICS_TOKEN, "/actuator/env")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void theTokenForMetricsOpensNothingElse() {
		assertThat(this.wallet.getWithToken(WalletApi.METRICS_TOKEN, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void everyoneCanAskWhetherTheApplicationIsHealthy() {
		assertThat(this.mvc.get().uri("/actuator/health")).hasStatusOk().bodyText().contains("UP");
	}

	/** The platform that runs the application asks these two, and it has no token. */
	@ParameterizedTest
	@ValueSource(strings = { "/actuator/health/liveness", "/actuator/health/readiness" })
	void everyoneCanAskWhetherTheApplicationIsAliveAndReady(String probe) {
		assertThat(this.mvc.get().uri(probe)).hasStatusOk().bodyText().contains("UP");
		assertThat(this.mvc.post().uri(probe)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/actuator", "/actuator/env", "/actuator/health/db", "/actuator/health/liveness/ping" })
	void nothingElseOfTheActuatorIsOpen(String path) {
		assertThat(this.mvc.get().uri(path)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

}
