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
		Money before = sentOnDayOf(userId, now).plus(amount.negated());
		Money remaining = this.daily.plus(before.negated());
		if (amount.centavos() > remaining.centavos()) {
			throw new DailyLimitExceededException(this.daily, notNegative(remaining));
		}
	}

	private Money sentOnDayOf(UUID userId, Instant now) {
		Instant midnight = now.atZone(MANILA).toLocalDate().atStartOfDay(MANILA).toInstant();
		return new Money(this.transactions.sumOfTransfersSince(userId, midnight));
	}

	/** The limit may have been lowered after the user sent more than it. */
	private static Money notNegative(Money amount) {
		return new Money(Math.max(0, amount.centavos()));
	}

}
