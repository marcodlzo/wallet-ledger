package com.example.wallet.ledger;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Days and months of this ledger start at midnight in the Philippines, wherever the server runs. */
final class ManilaTime {

	private static final ZoneId ZONE = ZoneId.of("Asia/Manila");

	private ManilaTime() {
	}

	static ZonedDateTime of(Instant instant) {
		return instant.atZone(ZONE);
	}

	static Instant startOf(LocalDate day) {
		return day.atStartOfDay(ZONE).toInstant();
	}

}
