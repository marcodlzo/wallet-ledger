package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class TimingsTest {

	private final Timings timings = new Timings("transfer");

	@Test
	void findsTheMedianAndTheSlowestRequests() {
		IntStream.rangeClosed(1, 20).map((i) -> 21 - i).forEach((i) -> this.timings.add(Duration.ofMillis(i)));

		assertThat(this.timings.percentile(50)).isEqualTo(Duration.ofMillis(10));
		assertThat(this.timings.percentile(95)).isEqualTo(Duration.ofMillis(19));
		assertThat(this.timings.percentile(100)).isEqualTo(Duration.ofMillis(20));
	}

	@Test
	void oneRequestIsItsOwnMedian() {
		this.timings.add(Duration.ofMillis(7));

		assertThat(this.timings.percentile(50)).isEqualTo(Duration.ofMillis(7));
	}

	@Test
	void summarizesSpeedAndErrors() {
		this.timings.add(Duration.ofMillis(5));
		this.timings.add(Duration.ofMillis(5));
		this.timings.addError("500");
		this.timings.addError("500");

		assertThat(this.timings.summary(Duration.ofSeconds(4))).startsWith("transfer")
			.contains(" 0.5 per second", " 5.0 ms", "{500=2}");
	}

	@Test
	void summarizesThatNothingWasAnswered() {
		assertThat(this.timings.summary(Duration.ofSeconds(4))).contains("nothing was answered");
	}

}
