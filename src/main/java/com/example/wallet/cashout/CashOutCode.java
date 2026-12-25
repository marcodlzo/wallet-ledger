package com.example.wallet.cashout;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.example.wallet.money.Money;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The consent of a customer to take an amount of cash from their account. */
@Entity
@Table(name = "cash_out_codes")
class CashOutCode {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private UUID userId;

	private UUID accountId;

	private String codeHash;

	private long amount;

	private Instant createdAt;

	private Instant expiresAt;

	private Instant usedAt;

	protected CashOutCode() {
	}

	CashOutCode(UUID userId, UUID accountId, String codeHash, Money amount, Duration lifetime) {
		this.userId = userId;
		this.accountId = accountId;
		this.codeHash = codeHash;
		this.amount = amount.centavos();
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		this.expiresAt = this.createdAt.plus(lifetime);
	}

	Status statusAt(Instant now) {
		if (this.usedAt != null) {
			return Status.USED;
		}
		return now.isBefore(this.expiresAt) ? Status.OPEN : Status.EXPIRED;
	}

	UUID getId() {
		return this.id;
	}

	UUID getAccountId() {
		return this.accountId;
	}

	Money getAmount() {
		return new Money(this.amount);
	}

	Instant getCreatedAt() {
		return this.createdAt;
	}

	Instant getExpiresAt() {
		return this.expiresAt;
	}

	enum Status {

		OPEN, USED,

		/** Also after the customer cancelled it or asked for a new one. */
		EXPIRED

	}

}
