package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** How the web page is served. {@link WebAppTest} covers what it does. */
@IntegrationTest
class WebPageTest {

	@Autowired
	MockMvcTester mvc;

	@ParameterizedTest
	@ValueSource(strings = { "/", "/index.html", "/assets/app.js", "/assets/app.css" })
	void thePageLoadsWithoutLogin(String path) {
		assertThat(this.mvc.get().uri(path)).hasStatusOk();
	}

	@Test
	void thePageOnlyRunsItsOwnScripts() {
		assertThat(this.mvc.get().uri("/index.html")).headers()
			.hasHeaderSatisfying("Content-Security-Policy",
					(policy) -> assertThat(policy.getFirst()).contains("default-src 'none'", "script-src 'self'")
						.doesNotContain("unsafe"));
	}

	@Test
	void otherPathsStillRequireLogin() {
		assertThat(this.mvc.get().uri("/anything-else")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

}
