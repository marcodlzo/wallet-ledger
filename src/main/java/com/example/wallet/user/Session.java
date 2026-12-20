package com.example.wallet.user;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One login on one device. Deleting the row logs that device out. */
@Entity
@Table(name = "sessions")
class Session {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private UUID userId;

	private UUID knownDeviceId;

	private String device;

	private Instant createdAt;

	private Instant expiresAt;

	protected Session() {
	}

	Session(UUID userId, UUID knownDeviceId, String device, Duration lifetime) {
		this.userId = userId;
		this.knownDeviceId = knownDeviceId;
		this.device = device;
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		this.expiresAt = this.createdAt.plus(lifetime);
	}

	UUID getId() {
		return this.id;
	}

	String getDevice() {
		return this.device;
	}

	Instant getCreatedAt() {
		return this.createdAt;
	}

	Instant getExpiresAt() {
		return this.expiresAt;
	}

}
