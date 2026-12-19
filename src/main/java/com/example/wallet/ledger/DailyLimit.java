package com.example.wallet.ledger;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import com.example.wallet.money.Money;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Limits what a stolen login can cost. It counts per user, because a limit per account
 * could be avoided by opening more accounts.
 */
@Component
@EnableConfigurationProperties(LimitProperties.class)
class DailyLimit {

	private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

	private final LedgerTransactionRepository transactions;

	private final Money daily;

	DailyLimit(LedgerTransactionRepository transactions, LimitProperties limits) {
		this.transactions = transactions;
		this.daily = Money.ofPesos(limits.dailyTransfer());
	}

	/**
	 * Call this inside the transaction of the transfer, after inserting it. The lock makes
	 * transfers from different accounts of one user queue, so each sees the one before it.
	 */
	void check(UUID userId, Money amount, Instant now) {
		this.transactions.lockSender(userId);
		Money left = leftOnDayOf(userId, now);
		if (left.centavos() < 0) {
			throw new DailyLimitExceededException(this.daily, notNegative(left.plus(amount)));
		}
	}

	Status statusOf(UUID userId, Instant now) {
		return new Status(this.daily, notNegative(leftOnDayOf(userId, now)));
	}

	private Money leftOnDayOf(UUID userId, Instant now) {
		Instant midnight = now.atZone(MANILA).toLocalDate().atStartOfDay(MANILA).toInstant();
		Money sent = new Money(this.transactions.sumOfTransfersSince(userId, midnight));
		return this.daily.plus(sent.negated());
	}

	/** The limit may have been lowered after the user sent more than it. */
	private static Money notNegative(Money amount) {
		return new Money(Math.max(0, amount.centavos()));
	}

	/** @param remaining how much the user can still send today */
	record Status(Money daily, Money remaining) {
	}

}
