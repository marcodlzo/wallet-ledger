package com.example.wallet.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A login, or a wrong password. The typed password is not stored, not even as a hash, because it
 * is often the right one with a typing mistake, or the password of another website.
 */
@Entity
@Table(name = "login_attempts")
class LoginAttempt {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private UUID userId;

	private boolean successful;

	private String device;

	private boolean knownDevice;

	private Instant attemptedAt;

	protected LoginAttempt() {
	}

	LoginAttempt(UUID userId, boolean successful, String device, boolean knownDevice) {
		this.userId = userId;
		this.successful = successful;
		this.device = device;
		this.knownDevice = knownDevice;
		this.attemptedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	boolean isSuccessful() {
		return this.successful;
	}

	String getDevice() {
		return this.device;
	}

	boolean isKnownDevice() {
		return this.knownDevice;
	}

	Instant getAttemptedAt() {
		return this.attemptedAt;
	}

}
