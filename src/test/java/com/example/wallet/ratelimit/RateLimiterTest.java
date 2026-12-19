package com.example.wallet.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import com.example.wallet.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class RateLimiterTest {

	@Autowired
	RateLimiter limiter;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transaction;

	String key = "test:" + UUID.randomUUID();

	@Test
	void refusesAttemptsAboveTheLimitAndSaysWhenToRetry() {
		attempt();
		attempt();

		assertThatExceptionOfType(RateLimitedException.class).isThrownBy(this::attempt)
			.satisfies((ex) -> assertThat(ex.getRetryAfter()).isBetween(Duration.ofSeconds(50), Duration.ofMinutes(1)));
	}

	@Test
	void countsEachKeySeparately() {
		attempt();
		attempt();

		assertThatNoException().isThrownBy(() -> this.limiter.attempt(this.key + "-other", 2, Duration.ofMinutes(1)));
	}

	@Test
	void startsAgainWhenTheWindowEnds() {
		attempt();
		attempt();
		this.jdbc.sql("UPDATE rate_limits SET window_ends_at = now() - interval '1 second' WHERE key = ?")
			.param(this.key)
			.update();

		assertThatNoException().isThrownBy(this::attempt);
	}

	@Test
	void startsAgainAfterAReset() {
		attempt();
		attempt();
		this.limiter.reset(this.key);

		assertThatNoException().isThrownBy(this::attempt);
	}

	@Test
	void parallelAttemptsCannotSlipPastTheLimit() {
		AtomicInteger allowed = new AtomicInteger();

		IntStream.range(0, 20).parallel().forEach((i) -> {
			try {
				attempt();
				allowed.incrementAndGet();
			}
			catch (RateLimitedException ex) {
				// Expected for all but two.
			}
		});

		assertThat(allowed).hasValue(2);
	}

	@Test
	void deletesOnlyTheWindowsThatHaveEnded() {
		attempt();
		this.limiter.attempt(this.key + "-ended", 2, Duration.ZERO);

		this.limiter.deleteEnded();

		assertThat(this.jdbc.sql("SELECT key FROM rate_limits WHERE key LIKE ?")
			.param(this.key + "%")
			.query(String.class)
			.list()).containsExactly(this.key);
	}

	@Test
	void refusesToRunInsideATransaction() {
		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> this.transaction.executeWithoutResult((status) -> attempt()));
	}

	private void attempt() {
		this.limiter.attempt(this.key, 2, Duration.ofMinutes(1));
	}

}
