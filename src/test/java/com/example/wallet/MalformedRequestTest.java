package com.example.wallet;

import static com.example.wallet.WalletApi.PASSWORD;
import static com.example.wallet.WalletApi.newMobileNumber;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * Requests that Java's own HTTP clients refuse to send. They go through a plain socket to the
 * real server, because Tomcat and the firewall of Spring Security are what stumbles over them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, WalletApi.class })
@ExtendWith(OutputCaptureExtension.class)
class MalformedRequestTest {

	/** In UTF-8, the last letter ends with the byte 0x89. In a header, that is a control character. */
	private static final String REFUSED_BY_THE_FIREWALL = "CafÉ";

	/** The same word with a last byte that is not a control character. */
	private static final String ACCEPTED_BY_THE_FIREWALL = "Café";

	@LocalServerPort
	int port;

	@Autowired
	WalletApi wallet;

	@Test
	void refusesABrowserNameWithAControlCharacter(CapturedOutput output) throws IOException {
		String mobileNumber = newMobileNumber();
		this.wallet.register(mobileNumber, "Dina Santos", PASSWORD);
		String login = "{\"mobileNumber\":\"%s\",\"password\":\"%s\"}".formatted(mobileNumber, PASSWORD);

		assertThat(post("/api/login", "User-Agent: " + ACCEPTED_BY_THE_FIREWALL, login)).startsWith("HTTP/1.1 200");
		assertThatIsBadRequest(post("/api/login", "User-Agent: " + REFUSED_BY_THE_FIREWALL, login), output);
	}

	@Test
	void refusesAnIdempotencyKeyWithAControlCharacter(CapturedOutput output) throws IOException {
		UUID ana = this.wallet.openAccount("Malformed Ana");
		String headers = "Authorization: Bearer " + this.wallet.tokenOf("Malformed Ana") + "\r\nIdempotency-Key: "
				+ REFUSED_BY_THE_FIREWALL;
		String transfer = "{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":\"1.00\"}".formatted(ana,
				UUID.randomUUID());

		assertThatIsBadRequest(post("/api/transfers", headers, transfer), output);
	}

	/** Counting refused payments reads the header, also when the request itself does not need it. */
	@Test
	void anUnusedIdempotencyKeyDoesNotChangeTheAnswer(CapturedOutput output) throws IOException {
		String login = "{\"mobileNumber\":\"%s\",\"password\":\"%s\"}".formatted(newMobileNumber(), PASSWORD);

		String response = post("/api/login", "Idempotency-Key: " + REFUSED_BY_THE_FIREWALL, login);

		assertThat(response).startsWith("HTTP/1.1 401").contains("\"title\":\"Login failed\"");
		assertThat(output).doesNotContain("ERROR");
	}

	/** Tomcat decodes the parameters only when a controller asks for one. */
	@Test
	void refusesABrokenEscapeInAParameter(CapturedOutput output) throws IOException {
		UUID ana = this.wallet.openAccount("Malformed Ana");
		String path = "/api/accounts/" + ana + "/entries?before=";

		assertThat(getAs("Malformed Ana", path + "%30")).contains("\"title\":\"Bad Request\"");
		assertThatIsBadRequest(getAs("Malformed Ana", path + "%zz"), output);
	}

	private static void assertThatIsBadRequest(String response, CapturedOutput output) {
		assertThat(response).startsWith("HTTP/1.1 400")
			.containsIgnoringCase("Content-Type: application/problem+json")
			.contains("\"title\":\"Malformed request\"");
		assertThat(output).doesNotContain("ERROR");
	}

	private String getAs(String person, String path) throws IOException {
		return send("GET " + path + " HTTP/1.1\r\nAuthorization: Bearer " + this.wallet.tokenOf(person) + "\r\n", "");
	}

	private String post(String path, String headers, String json) throws IOException {
		return send("POST " + path + " HTTP/1.1\r\n" + headers + "\r\nContent-Type: application/json\r\nContent-Length: "
				+ json.length() + "\r\n", json);
	}

	private String send(String head, String body) throws IOException {
		try (Socket socket = new Socket("localhost", this.port)) {
			socket.setSoTimeout(10_000);
			String request = head + "Host: localhost\r\nConnection: close\r\n\r\n" + body;
			socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

}
