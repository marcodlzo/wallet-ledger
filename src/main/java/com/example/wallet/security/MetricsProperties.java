package com.example.wallet.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param token what the monitoring system sends to read the metrics. If absent, nobody can read them. */
@ConfigurationProperties("wallet.metrics")
record MetricsProperties(String token) {

}
