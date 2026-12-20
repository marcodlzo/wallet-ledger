package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@IntegrationTest
class ApiDocumentationTest {

	@Autowired
	MockMvcTester mvc;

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

	@Test
	void theDocumentationCanBeReadWithoutLogin() {
		assertThat(this.mvc.get().uri("/v3/api-docs")).hasStatusOk();
		assertThat(this.mvc.get().uri("/swagger-ui/index.html")).hasStatusOk();
	}

	@Test
	void theDocumentationSaysHowToLogIn() {
		assertThat(this.mvc.get().uri("/v3/api-docs")).bodyJson()
			.extractingPath("$.components.securitySchemes.token.scheme")
			.isEqualTo("bearer");
	}

	@Test
	void amountsAreDocumentedAsText() throws Exception {
		assertThat(read("$.components.schemas.Receipt.properties.amount.type").toString()).isEqualTo("string");
	}

	@Test
	void valuesFromTheTokenAreNotDocumentedAsParameters() throws Exception {
		assertThat((List<?>) read("$.paths['/api/transfers'].post.parameters[*].name")).hasSize(1)
			.first()
			.isEqualTo("Idempotency-Key");
	}

	private Object read(String path) throws Exception {
		return JsonPath.read(this.mvc.get().uri("/v3/api-docs").exchange().getResponse().getContentAsString(), path);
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
