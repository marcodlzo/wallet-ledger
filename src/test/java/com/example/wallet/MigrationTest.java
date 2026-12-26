package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Version 16 builds an index while payments continue, which can't happen in a transaction. So it can wait for
 * others, or stop halfway. Most tests here are about that. Each test has its own database, with the Flyway
 * settings of the application.
 */
@IntegrationTest
@Timeout(60)
class MigrationTest {

	@Autowired
	Flyway flyway;

	@Autowired
	JdbcConnectionDetails server;

	@Autowired
	JdbcClient jdbc;

	private DriverManagerDataSource database;

	@BeforeEach
	void createDatabase() {
		String name = "migration_" + UUID.randomUUID().toString().replace("-", "");
		this.jdbc.sql("CREATE DATABASE " + name).update();
		this.database = new DriverManagerDataSource(
				this.server.getJdbcUrl().replaceFirst("(//[^/]+/)[^?]*", "$1" + name), this.server.getUsername(),
				this.server.getPassword());
	}

	@Test
	void setsUpAnEmptyDatabase() {
		migrateTo("latest");

		assertThat(validIndexes()).isEqualTo(1);
	}

	@Test
	void upgradesADatabaseWithoutTheIndex() {
		migrateTo("15");
		assertThat(validIndexes()).isZero();

		migrateTo("latest");

		assertThat(validIndexes()).isEqualTo(1);
	}

	/** Everyone still sees what they were asked for before they could block anybody. */
	@Test
	void noOldRequestForMoneyIsWithheld() {
		migrateTo("16");
		JdbcClient.create(this.database).sql("""
				WITH people AS (
				    INSERT INTO users (id, mobile_number, full_name, password_hash, role)
				    VALUES (gen_random_uuid(), '+639170000001', 'Ana', '', 'USER'),
				           (gen_random_uuid(), '+639170000002', 'Ben', '', 'USER')
				    RETURNING id, full_name
				), ana AS (SELECT id FROM people WHERE full_name = 'Ana'), account AS (
				    INSERT INTO accounts (id, type, owner_id) SELECT gen_random_uuid(), 'USER', id FROM ana RETURNING id
				)
				INSERT INTO money_requests (id, requester_id, account_id, payer_id, amount, idempotency_key, status,
				                            created_at, expires_at)
				SELECT gen_random_uuid(), ana.id, account.id, ben.id, 100, 'key', 'OPEN', now(), now()
				FROM ana, account, people ben WHERE ben.full_name = 'Ben'
				""").update();

		migrateTo("latest");

		assertThat(JdbcClient.create(this.database)
			.sql("SELECT withheld FROM money_requests")
			.query(Boolean.class)
			.list()).containsExactly(false);
	}

	/** PostgreSQL keeps the unfinished index, which slows down payments and is never used. */
	@Test
	void replacesAnIndexThatWasNotFinished() throws Exception {
		migrateTo("15");
		try (Connection payment = openPayment(); Connection build = this.database.getConnection()) {
			execute(build, "SET lock_timeout = '100ms'");
			assertThatThrownBy(() -> execute(build,
					"CREATE INDEX CONCURRENTLY ledger_transactions_by_time ON ledger_transactions (created_at)"))
				.hasMessageContaining("lock timeout");
		}
		assertThat(indexes()).isEqualTo(1);
		assertThat(validIndexes()).isZero();

		migrateTo("latest");

		assertThat(indexes()).isEqualTo(1);
		assertThat(validIndexes()).isEqualTo(1);
	}

	/** The build has to wait for payments that started before it. Giving up would leave a failed migration behind. */
	@Test
	void waitsLongerForAPaymentThanOtherStatementsDo() throws Exception {
		migrateTo("15");
		this.database.setUrl(this.database.getUrl() + "&options=-c%20lock_timeout=100ms");

		try (Connection payment = openPayment()) {
			CompletableFuture<Void> migration = CompletableFuture.runAsync(() -> migrateTo("latest"));
			assertThat(migration).failsWithin(Duration.ofSeconds(3))
				.withThrowableOfType(TimeoutException.class);
			payment.rollback();
			assertThat(migration).succeedsWithin(Duration.ofSeconds(20));
		}

		assertThat(validIndexes()).isEqualTo(1);
	}

	/** The connection goes back to the pool, where payments use it. */
	@Test
	void keepsTheLockTimeoutOfTheConnection() throws Exception {
		try (Connection connection = this.database.getConnection()) {
			execute(connection, "SET lock_timeout = '5s'");
			SingleConnectionDataSource pool = new SingleConnectionDataSource(connection, true);

			migrateTo("latest", pool);

			assertThat(JdbcClient.create(pool).sql("SHOW lock_timeout").query(String.class).single()).isEqualTo("5s");
		}
	}

	private void migrateTo(String version) {
		migrateTo(version, this.database);
	}

	private void migrateTo(String version, DataSource source) {
		new FluentConfiguration().configuration(this.flyway.getConfiguration())
			.dataSource(source)
			.target(version)
			.load()
			.migrate();
	}

	/** A payment that is not committed yet, as far as an index build can tell. */
	private Connection openPayment() throws SQLException {
		Connection connection = this.database.getConnection();
		connection.setAutoCommit(false);
		execute(connection, "LOCK TABLE ledger_transactions IN ROW EXCLUSIVE MODE");
		return connection;
	}

	private static void execute(Connection connection, String sql) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private int indexes() {
		return count("true");
	}

	private int validIndexes() {
		return count("indisvalid");
	}

	private int count(String condition) {
		return JdbcClient.create(this.database)
			.sql("SELECT count(*) FROM pg_index WHERE indexrelid = to_regclass('ledger_transactions_by_time') AND "
					+ condition)
			.query(Integer.class)
			.single();
	}

}
