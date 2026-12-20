package com.example.wallet;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * Full application context against a real PostgreSQL container. Tests that share this
 * annotation share one cached context, so the container starts once per test run.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = { "wallet.agent.mobile-number=" + WalletApi.AGENT_MOBILE_NUMBER,
		"wallet.agent.password=" + WalletApi.AGENT_PASSWORD, "wallet.metrics.token=" + WalletApi.METRICS_TOKEN })
@AutoConfigureMockMvc
@AutoConfigureMetrics
@Import({ TestcontainersConfiguration.class, WalletApi.class })
public @interface IntegrationTest {

}
