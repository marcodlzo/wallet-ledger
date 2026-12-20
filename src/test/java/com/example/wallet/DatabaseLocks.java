package com.example.wallet;

import java.time.Duration;

import org.awaitility.Awaitility;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Lets a test stop another thread at a lock, to try what happens when two requests meet there. */
public final class DatabaseLocks {

	private DatabaseLocks() {
	}

	/**
	 * Call this in the transaction that holds the lock. It reads pg_locks because pg_stat_activity
	 * keeps giving the same answer until the end of a transaction.
	 */
	public static void waitUntilSomeoneIsBlockedByThisTransaction(JdbcClient jdbc) {
		// Another thread would use another connection, and so another transaction.
		Awaitility.await()
			.pollInSameThread()
			.pollInterval(Duration.ofMillis(10))
			.atMost(Duration.ofSeconds(20))
			.until(() -> jdbc
				.sql("""
						SELECT EXISTS (SELECT FROM pg_locks
						               WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))
						""")
				.query(Boolean.class)
				.single());
	}

}
