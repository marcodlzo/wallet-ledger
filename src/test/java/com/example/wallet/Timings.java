package com.example.wallet;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Collects how long one kind of request took in the load test. Many threads can add to it at once. */
final class Timings {

	private final String name;

	private final Queue<Long> nanos = new ConcurrentLinkedQueue<>();

	private final Map<String, Integer> errors = new ConcurrentHashMap<>();

	Timings(String name) {
		this.name = name;
	}

	void add(Duration time) {
		this.nanos.add(time.toNanos());
	}

	void addError(String kind) {
		this.errors.merge(kind, 1, Integer::sum);
	}

	int count() {
		return this.nanos.size();
	}

	/** At least this percentage of the requests took this long or less. */
	Duration percentile(int percent) {
		List<Long> sorted = this.nanos.stream().sorted().toList();
		int rank = Math.ceilDiv(sorted.size() * percent, 100);
		return Duration.ofNanos(sorted.get(rank - 1));
	}

	String summary(Duration elapsed) {
		if (this.nanos.isEmpty()) {
			return "%-14s nothing was answered, errors: %s".formatted(this.name, this.errors);
		}
		return String.format(Locale.ROOT, "%-14s %8.1f per second   median %7.1f ms   95%% within %7.1f ms   errors: %s",
				this.name, count() / seconds(elapsed), millis(percentile(50)), millis(percentile(95)),
				this.errors.isEmpty() ? "none" : this.errors);
	}

	private static double seconds(Duration time) {
		return time.toNanos() / 1e9;
	}

	private static double millis(Duration time) {
		return time.toNanos() / 1e6;
	}

}
