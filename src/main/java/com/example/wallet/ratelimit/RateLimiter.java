package com.example.wallet.ratelimit;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Allows a number of attempts in a fixed window. The window starts at the first attempt.
 * <p>
 * Must not be called inside a transaction. A rollback would erase the count, and a second
 * connection for each request could use up the connection pool and block every request.
 */
@Component
@Transactional(propagation = Propagation.NEVER)
public class RateLimiter {

	private static final Log logger = LogFactory.getLog(RateLimiter.class);

	private final JdbcClient jdbc;

	RateLimiter(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Counts in one statement, so parallel attempts cannot slip past the limit. */
	public void attempt(String key, int limit, Duration window) {
		Count count = this.jdbc.sql("""
				INSERT INTO rate_limits AS r (key, attempts, window_ends_at)
				VALUES (:key, 1, now() + :seconds * interval '1 second')
				ON CONFLICT (key) DO UPDATE SET
				    attempts = CASE WHEN r.window_ends_at <= now() THEN 1 ELSE r.attempts + 1 END,
				    window_ends_at = CASE WHEN r.window_ends_at <= now() THEN excluded.window_ends_at
				                          ELSE r.window_ends_at END
				RETURNING attempts, window_ends_at, now() AS checked_at
				""").param("key", key).param("seconds", window.toSeconds()).query(Count.class).single();
		if (count.attempts() > limit) {
			throw new RateLimitedException(Duration.between(count.checkedAt(), count.windowEndsAt()));
		}
	}

	/** Starts counting again from zero, for example after a successful login. */
	public void reset(String key) {
		this.jdbc.sql("DELETE FROM rate_limits WHERE key = ?").param(key).update();
	}

	/** A window that has ended no longer limits anything. This only stops the table from growing forever. */
	@Scheduled(cron = "0 15 3 * * *", zone = "Asia/Manila")
	void deleteEnded() {
		int deleted = this.jdbc.sql("DELETE FROM rate_limits WHERE window_ends_at <= now()").update();
		logger.info("Deleted " + deleted + " ended rate limits");
	}

	private record Count(int attempts, OffsetDateTime windowEndsAt, OffsetDateTime checkedAt) {
	}

}
