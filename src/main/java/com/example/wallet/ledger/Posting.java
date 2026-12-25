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
 * @param customerId whose money an agent pays out, or null
 * @param consent what the customer agreed to, or null
 * @param moneyRequestId the request of the recipient that this pays, or null
 */
record Posting(TransactionType type, UUID requestedBy, String idempotencyKey, UUID from, UUID to, Money amount,
		String note, UUID reverses, UUID customerId, Consent consent, UUID moneyRequestId) {

	static Posting cashIn(UUID agentId, String idempotencyKey, UUID accountId, Money amount) {
		return new Posting(TransactionType.CASH_IN, agentId, idempotencyKey, CashAccounts.pickOne(), accountId, amount,
				null, null, null, null, null);
	}

	static Posting cashOut(UUID agentId, String idempotencyKey, UUID customerId, UUID accountId, Money amount,
			Consent consent) {
		return new Posting(TransactionType.CASH_OUT, agentId, idempotencyKey, accountId, CashAccounts.pickOne(), amount,
				null, null, customerId, consent, null);
	}

	static Posting transfer(UUID userId, String idempotencyKey, UUID from, UUID to, Money amount, String note,
			UUID moneyRequestId) {
		return new Posting(TransactionType.TRANSFER, userId, idempotencyKey, from, to, amount, note, null, null,
				null, moneyRequestId);
	}

	/** @param cashAccount the one that the cash-in used, so that both accounts are as they were before it */
	static Posting reversal(UUID agentId, String idempotencyKey, UUID accountId, UUID cashAccount,
			LedgerTransaction cashIn) {
		return new Posting(TransactionType.REVERSAL, agentId, idempotencyKey, accountId, cashAccount,
				cashIn.getAmount(), null, cashIn.getId(), null, null, null);
	}

	/** Tells a retry from a different request that uses the same key by mistake. */
	boolean isRetryOf(LedgerTransaction original) {
		return original.wasCreatedBy(fingerprint())
				|| (this.consent != null && isRetryOfCashOutWithoutConsent(original));
	}

	/**
	 * Cash-outs were once stored without the consent. A consent that was given after such a cash-out is
	 * not the one it used. The ones given before it can't pay out anything more, because a customer has
	 * only one at a time. Can be removed two days after the update, when all older codes are deleted.
	 */
	private boolean isRetryOfCashOutWithoutConsent(LedgerTransaction original) {
		return original.wasCreatedBy(fingerprint(null)) && !this.consent.givenAt().isAfter(original.getCreatedAt());
	}

	String fingerprint() {
		return fingerprint((this.consent != null) ? this.consent.id() : null);
	}

	private String fingerprint(UUID consentId) {
		return Stream
			.of(this.type, requested(this.from), requested(this.to), this.amount.centavos(), this.note, this.reverses,
					consentId, this.moneyRequestId)
			.filter(Objects::nonNull)
			.map(Object::toString)
			.collect(Collectors.joining(":"));
	}

	/**
	 * A retry can pick another cash account, but nobody asked for a certain one. So they all
	 * count as the first, which is also what the fingerprints from before the split contain.
	 */
	private static UUID requested(UUID accountId) {
		return CashAccounts.ALL.contains(accountId) ? LedgerService.CASH_ACCOUNT : accountId;
	}

}
