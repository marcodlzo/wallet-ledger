package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@IntegrationTest
class RequestIdTest {

	@Autowired
	MockMvcTester mvc;

	@AfterEach
	void clear() {
		MDC.clear();
	}

	@Test
	void everyResponseHasItsOwnId() {
		String first = requestIdOf("/");
		String second = requestIdOf("/api/me");

		assertThat(first).matches("[0-9a-f]{16}");
		assertThat(second).matches("[0-9a-f]{16}").isNotEqualTo(first);
	}

	/** Otherwise anyone could write text of their choice into the log. */
	@Test
	void ignoresAnIdFromTheClient() {
		assertThat(this.mvc.get().uri("/").header("X-Request-Id", "forged")).headers()
			.hasHeaderSatisfying("X-Request-Id", (values) -> assertThat(values).hasSize(1).doesNotContain("forged"));
	}

	@Test
	void anUnexpectedErrorShowsTheIdButNotTheCause() {
		MDC.put(RequestIdFilter.MDC_KEY, "0123456789abcdef");

		ProblemDetail problem = new ApiExceptionHandler().handle(new IllegalStateException("password of the database"));

		assertThat(problem.getStatus()).isEqualTo(500);
		assertThat(problem.getDetail()).contains("0123456789abcdef").doesNotContain("database");
	}

	private String requestIdOf(String path) {
		return this.mvc.get().uri(path).exchange().getResponse().getHeader("X-Request-Id");
	}

}
