package com.example.wallet.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A browser or phone on which the user logged in before. A random token proves that it is the same one. */
@Entity
@Table(name = "known_devices")
class KnownDevice {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private UUID userId;

	private String tokenHash;

	private Instant lastUsedAt;

	protected KnownDevice() {
	}

	KnownDevice(UUID userId, String tokenHash) {
		this.userId = userId;
		this.tokenHash = tokenHash;
		this.lastUsedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	UUID getId() {
		return this.id;
	}

	String getTokenHash() {
		return this.tokenHash;
	}

}
