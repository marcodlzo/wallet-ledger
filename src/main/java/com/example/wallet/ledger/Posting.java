package com.example.wallet.ledger;

import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.example.wallet.money.Money;

/**
 * A request to move money from one account to another.
 *
 * @param note shown to both people, or null
 * @param reverses the transaction that this one takes back, or null
 */
record Posting(TransactionType type, UUID requestedBy, String idempotencyKey, UUID from, UUID to, Money amount,
		String note, UUID reverses) {

	/** Tells a retry from a different request that uses the same key by mistake. */
	String fingerprint() {
		return Stream.of(this.type, this.from, this.to, this.amount.centavos(), this.note, this.reverses)
			.filter(Objects::nonNull)
			.map(Object::toString)
			.collect(Collectors.joining(":"));
	}

}
