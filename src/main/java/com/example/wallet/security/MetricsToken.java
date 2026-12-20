package com.example.wallet.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;

/**
 * Accepts the one token of the monitoring system. That is a program and not a user, so it
 * has no login, and the tokens of users do not work here.
 */
final class MetricsToken implements OpaqueTokenIntrospector {

	private static final int LEAST_CHARACTERS = 32;

	/** Null if there is no token, so nothing is accepted. */
	private final byte[] expected;

	MetricsToken(String token) {
		if (token == null || token.isBlank()) {
			this.expected = null;
			return;
		}
		// Nothing limits how often someone can guess, so a short one is not safe.
		if (token.length() < LEAST_CHARACTERS) {
			throw new IllegalStateException(
					"wallet.metrics.token must have at least %d characters".formatted(LEAST_CHARACTERS));
		}
		this.expected = token.getBytes(StandardCharsets.UTF_8);
	}

	/** Compares in constant time, so the response time does not show how much of a guess was right. */
	@Override
	public OAuth2AuthenticatedPrincipal introspect(String token) {
		if (this.expected == null || !MessageDigest.isEqual(this.expected, token.getBytes(StandardCharsets.UTF_8))) {
			throw new BadOpaqueTokenException("This is not the token for metrics");
		}
		return new DefaultOAuth2AuthenticatedPrincipal(Map.of("sub", "monitoring"), List.of());
	}

}
