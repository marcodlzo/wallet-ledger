package com.example.wallet.ledger;

import java.time.Instant;
import java.util.UUID;

import com.example.wallet.money.Money;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Written by {@link LedgerTransactionRepository#insertIfKeyIsNew}, then only read. */
@Entity
@Immutable
@Table(name = "ledger_transactions")
class LedgerTransaction {

	@Id
	private UUID id;

	@Enumerated(EnumType.STRING)
	private TransactionType type;

	private long amount;

	private UUID requestedBy;

	private String idempotencyKey;

	private String requestFingerprint;

	private String note;

	private UUID reverses;

	private UUID customerId;

	/** Null if it was stored before the ledger recorded this. */
	private Boolean paysRequest;

	private Instant createdAt;

	protected LedgerTransaction() {
	}

	boolean wasCreatedBy(String fingerprint) {
		return this.requestFingerprint.equals(fingerprint);
	}

	Receipt toReceipt() {
		return new Receipt(this.id, this.type, getAmount(), this.createdAt);
	}

	Money getAmount() {
		return new Money(this.amount);
	}

	UUID getId() {
		return this.id;
	}

	TransactionType getType() {
		return this.type;
	}

	String getNote() {
		return this.note;
	}

	Instant getCreatedAt() {
		return this.createdAt;
	}

}
