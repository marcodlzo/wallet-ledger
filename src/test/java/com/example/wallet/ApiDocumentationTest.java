package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@IntegrationTest
class ApiDocumentationTest {

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping mapping;

	@Test
	void theReadmeListsEveryEndpoint() throws IOException {
		List<String> listed = Pattern.compile("(?m)^\\| ([A-Z]+) \\| `(/api/[^`?]+)[^`]*` \\|")
			.matcher(Files.readString(Path.of("README.md")))
			.results()
			.map((row) -> row.group(1) + " " + row.group(2))
			.toList();

		assertThat(listed).containsExactlyInAnyOrderElementsOf(endpoints());
	}

	private List<String> endpoints() {
		return this.mapping.getHandlerMethods()
			.keySet()
			.stream()
			.filter((info) -> info.getPatternValues().stream().anyMatch((path) -> path.startsWith("/api/")))
			.flatMap(ApiDocumentationTest::describe)
			.toList();
	}

	private static Stream<String> describe(RequestMappingInfo info) {
		return info.getMethodsCondition()
			.getMethods()
			.stream()
			.flatMap((method) -> info.getPatternValues().stream().map((path) -> method + " " + path));
	}

}
