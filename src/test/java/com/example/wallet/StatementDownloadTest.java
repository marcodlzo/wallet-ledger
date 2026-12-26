package com.example.wallet;

import static com.example.wallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.zaxxer.hikari.HikariDataSource;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Downloads long statements from the real server over a slow connection. The client reads only the
 * headers at first, so the server has to wait with most of the statement still in the database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, WalletApi.class, StatementDownloadTest.SmallSendBuffer.class })
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class StatementDownloadTest {

	/** About 2 MB, much more than fits in the buffers between the server and the client. See {@link SmallSendBuffer}. */
	private static final int ENTRIES = 20_000;

	@LocalServerPort
	int port;

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	HikariDataSource connections;

	@Test
	void aPaymentDuringASlowDownloadIsLeftOut() throws IOException {
		UUID ana = openAccountWithManyEntries("Download Ana");
		UUID ben = this.wallet.openAccount("Download Ben");

		try (Download download = new Download("Download Ana", ana)) {
			// Other people need the connections to the database while this client is slow.
			waitUntilNoConnectionIsUsed();
			assertThat(this.wallet.transfer(newKey(), ana, ben, "5.00")).hasStatus(HttpStatus.CREATED);

			List<String> lines = download.readRest().lines().toList();

			assertThat(lines).hasSize(ENTRIES);
			for (int i = 0; i < ENTRIES; i++) {
				assertThat(lines.get(i)).contains(",Cash in,,1.00," + (i + 1) + ".00,");
			}
		}
	}

	/** An error message inside the file, or a normal end, would make half a statement look like a whole one. */
	@Test
	void aDownloadThatFailsHalfwayIsBrokenOff(CapturedOutput output) throws IOException {
		UUID ana = openAccountWithManyEntries("Download Broken");

		try (Download download = new Download("Download Broken", ana)) {
			waitUntilNoConnectionIsUsed();
			this.jdbc.sql("ALTER TABLE ledger_entries RENAME TO unreachable").update();
			try {
				assertThatExceptionOfType(EOFException.class).isThrownBy(download::readRest);
			}
			finally {
				this.jdbc.sql("ALTER TABLE unreachable RENAME TO ledger_entries").update();
			}
		}
		assertThat(output).contains("Request failed unexpectedly");
	}

	@Test
	void aCancelledDownloadIsNotAnError(CapturedOutput output) throws IOException {
		UUID ana = openAccountWithManyEntries("Download Quitter");

		try (Download download = new Download("Download Quitter", ana)) {
			waitUntilNoConnectionIsUsed();
		}

		Awaitility.await()
			.during(Duration.ofSeconds(1))
			.atMost(Duration.ofSeconds(5))
			.untilAsserted(() -> assertThat(output).doesNotContain("ERROR"));
	}

	/** For a while, because between two parts there is also a moment without one. */
	private void waitUntilNoConnectionIsUsed() {
		Awaitility.await()
			.during(Duration.ofMillis(300))
			.until(() -> this.connections.getHikariPoolMXBean().getActiveConnections() == 0);
	}

	/** Cash-ins of 1 peso each, all in this month. */
	private UUID openAccountWithManyEntries(String person) {
		UUID account = this.wallet.openAccount(person);
		UUID user = this.wallet.userId(person);
		this.transaction.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					CREATE TEMP TABLE many ON COMMIT DROP AS
					SELECT gen_random_uuid() AS id, number FROM generate_series(1, ?) AS number
					""").param(ENTRIES).update();
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint, created_at)
					SELECT id, 'CASH_IN', 100, ?, 'many-' || number, 'test', now() FROM many
					""").param(user).update();
			this.jdbc.sql("""
					INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
					SELECT id, '00000000-0000-0000-0000-000000000001', -100, -100 * number FROM many
					""").update();
			this.jdbc.sql("""
					INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
					SELECT id, ?, 100, 100 * number FROM many ORDER BY number
					""").param(account).update();
			this.jdbc.sql("UPDATE accounts SET balance = ? WHERE id = ?").params(100L * ENTRIES, account).update();
		});
		// PostgreSQL would do this by itself a minute later. Until then, it takes the tables for almost empty.
		this.jdbc.sql("ANALYZE").update();
		return account;
	}

	/** By itself, Linux lets the buffer grow to some megabytes, and then the server may be done before the test starts. */
	@TestConfiguration(proxyBeanMethods = false)
	static class SmallSendBuffer {

		@Bean
		WebServerFactoryCustomizer<TomcatServletWebServerFactory> smallSendBuffer() {
			return (factory) -> factory.addConnectorCustomizers(
					(connector) -> connector.setProperty("socket.txBufSize", Integer.toString(8 * 1024)));
		}

	}

	/** Reads the headers, and the statement only when asked to. */
	private final class Download implements AutoCloseable {

		private final Socket socket = new Socket();

		private final InputStream in;

		Download(String person, UUID accountId) throws IOException {
			// Before connecting, or the system would choose a larger one.
			this.socket.setReceiveBufferSize(8 * 1024);
			this.socket.setSoTimeout(20_000);
			this.socket.connect(new InetSocketAddress("localhost", StatementDownloadTest.this.port));
			this.socket.getOutputStream()
				.write("""
						GET /api/accounts/%s/statement?month=%s HTTP/1.1\r
						Host: localhost\r
						Authorization: Bearer %s\r
						\r
						""".formatted(accountId, YearMonth.now(ZoneId.of("Asia/Manila")),
						StatementDownloadTest.this.wallet.tokenOf(person)).getBytes(StandardCharsets.UTF_8));
			this.in = this.socket.getInputStream();
			assertThat(readLine()).startsWith("HTTP/1.1 200");
			String header;
			do {
				header = readLine();
			}
			while (!header.isEmpty());
		}

		/** Everything after the heading. The end of a chunked answer is an empty chunk, so a missing one shows. */
		String readRest() throws IOException {
			ByteArrayOutputStream body = new ByteArrayOutputStream();
			int size;
			do {
				size = Integer.parseInt(readLine(), 16);
				byte[] chunk = this.in.readNBytes(size);
				if (chunk.length < size) {
					throw new EOFException();
				}
				body.write(chunk);
				readLine();
			}
			while (size > 0);
			String text = body.toString(StandardCharsets.UTF_8);
			return text.substring(text.indexOf('\n') + 1);
		}

		private String readLine() throws IOException {
			StringBuilder line = new StringBuilder();
			for (int next = this.in.read(); next != '\n'; next = this.in.read()) {
				if (next == -1) {
					throw new EOFException();
				}
				line.append((char) next);
			}
			return line.toString().strip();
		}

		@Override
		public void close() throws IOException {
			this.socket.close();
		}

	}

}
