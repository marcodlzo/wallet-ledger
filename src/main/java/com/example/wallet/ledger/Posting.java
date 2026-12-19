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

	static Posting cashIn(UUID agentId, String idempotencyKey, UUID accountId, Money amount) {
		return new Posting(TransactionType.CASH_IN, agentId, idempotencyKey, LedgerService.CASH_IN_ACCOUNT, accountId,
				amount, null, null);
	}

	static Posting transfer(UUID userId, String idempotencyKey, UUID from, UUID to, Money amount, String note) {
		return new Posting(TransactionType.TRANSFER, userId, idempotencyKey, from, to, amount, note, null);
	}

	static Posting reversal(UUID agentId, String idempotencyKey, UUID accountId, LedgerTransaction cashIn) {
		return new Posting(TransactionType.REVERSAL, agentId, idempotencyKey, accountId, LedgerService.CASH_IN_ACCOUNT,
				cashIn.getAmount(), null, cashIn.getId());
	}

	/** Tells a retry from a different request that uses the same key by mistake. */
	String fingerprint() {
		return Stream.of(this.type, this.from, this.to, this.amount.centavos(), this.note, this.reverses)
			.filter(Objects::nonNull)
			.map(Object::toString)
			.collect(Collectors.joining(":"));
	}

}
