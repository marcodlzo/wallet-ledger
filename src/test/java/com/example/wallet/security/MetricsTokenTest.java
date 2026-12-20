package com.example.wallet.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;

class MetricsTokenTest {

	private static final String TOKEN = "a-metrics-token-of-32-characters";

	@Test
	void acceptsOnlyTheConfiguredToken() {
		MetricsToken token = new MetricsToken(TOKEN);

		assertThat(token.introspect(TOKEN).getName()).isEqualTo("monitoring");
		assertThatExceptionOfType(BadOpaqueTokenException.class).isThrownBy(() -> token.introspect(TOKEN + "x"));
		assertThatExceptionOfType(BadOpaqueTokenException.class).isThrownBy(() -> token.introspect(""));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " " })
	void withoutAConfiguredTokenNothingIsAccepted(String missing) {
		MetricsToken token = new MetricsToken(missing);

		assertThatExceptionOfType(BadOpaqueTokenException.class).isThrownBy(() -> token.introspect(""));
		assertThatExceptionOfType(BadOpaqueTokenException.class).isThrownBy(() -> token.introspect(" "));
		assertThatExceptionOfType(BadOpaqueTokenException.class).isThrownBy(() -> token.introspect("null"));
	}

	@Test
	void refusesATokenThatIsEasyToGuess() {
		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> new MetricsToken("prometheus"))
			.withMessageContaining("at least 32");
	}

}
