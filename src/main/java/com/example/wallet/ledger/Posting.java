package com.example.wallet.ledger;

import java.util.UUID;

import com.example.wallet.money.Money;

/**
 * A request to move money from one account to another.
 *
 * @param note shown to both people, or null
 */
record Posting(TransactionType type, UUID requestedBy, String idempotencyKey, UUID from, UUID to, Money amount,
		String note) {

	/** Tells a retry from a different request that uses the same key by mistake. */
	String fingerprint() {
		String fingerprint = "%s:%s:%s:%d".formatted(this.type, this.from, this.to, this.amount.centavos());
		return (this.note != null) ? fingerprint + ":" + this.note : fingerprint;
	}

}
