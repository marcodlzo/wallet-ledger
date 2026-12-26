package com.example.wallet.moneyrequest;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import com.example.wallet.money.Money;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Someone asks another person for money. Nothing moves until that person pays. */
@Entity
@Table(name = "money_requests")
class MoneyRequest {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private UUID requesterId;

	/** Where the money goes. It belongs to the requester. */
	private UUID accountId;

	private UUID payerId;

	private long amount;

	private String note;

	private String idempotencyKey;

	@Enumerated(EnumType.STRING)
	private Status status;

	private Instant createdAt;

	private Instant expiresAt;

	private Instant closedAt;

	/** The payer had blocked the requester, so only the requester can see it. */
	private boolean withheld;

	protected MoneyRequest() {
	}

	/** @param note shown to both people, or null */
	MoneyRequest(UUID requesterId, String idempotencyKey, UUID accountId, UUID payerId, Money amount, String note,
			Duration lifetime) {
		this.requesterId = requesterId;
		this.idempotencyKey = idempotencyKey;
		this.accountId = accountId;
		this.payerId = payerId;
		this.amount = amount.centavos();
		this.note = note;
		this.status = Status.OPEN;
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		this.expiresAt = this.createdAt.plus(lifetime);
	}

	void withhold() {
		this.withheld = true;
	}

	/** Tells a retry from a different request that uses the same key by mistake. */
	boolean asksForTheSameAs(MoneyRequest other) {
		return this.accountId.equals(other.accountId) && this.payerId.equals(other.payerId)
				&& this.amount == other.amount && Objects.equals(this.note, other.note);
	}

	Status statusAt(Instant now) {
		return (this.status == Status.OPEN && !now.isBefore(this.expiresAt)) ? Status.EXPIRED : this.status;
	}

	UUID getId() {
		return this.id;
	}

	UUID getRequesterId() {
		return this.requesterId;
	}

	String getIdempotencyKey() {
		return this.idempotencyKey;
	}

	UUID getAccountId() {
		return this.accountId;
	}

	UUID getPayerId() {
		return this.payerId;
	}

	Money getAmount() {
		return new Money(this.amount);
	}

	String getNote() {
		return this.note;
	}

	Instant getCreatedAt() {
		return this.createdAt;
	}

	Instant getExpiresAt() {
		return this.expiresAt;
	}

	enum Status {

		OPEN, PAID,

		/** By the person who was asked. */
		DECLINED,

		/** By the person who asked. */
		CANCELLED,

		/** Never stored. A request that is still open becomes this when its time is over. */
		EXPIRED

	}

}
