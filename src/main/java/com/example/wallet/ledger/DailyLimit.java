package com.example.wallet.ledger;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.example.wallet.money.Money;
import com.example.wallet.user.UserService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Limits what a stolen login can cost. It counts per user, because a limit per account
 * could be avoided by opening more accounts.
 */
@Component
@EnableConfigurationProperties(LimitProperties.class)
class DailyLimit {

	private final LedgerTransactionRepository transactions;

	private final UserService users;

	private final Money daily;

	DailyLimit(LedgerTransactionRepository transactions, UserService users, LimitProperties limits) {
		this.transactions = transactions;
		this.users = users;
		this.daily = Money.ofPesos(limits.dailyTransfer());
	}

	/** Call this inside the transaction of the transfer, after inserting it. */
	void checkTransfer(UUID userId, Money amount, Instant now) {
		Money left = lockAndGetLeft(userId, now);
		if (left.centavos() < 0) {
			throw new DailyLimitExceededException(this.daily, notNegative(left.plus(amount)));
		}
	}

	/** Call this inside the transaction of the cash-out, after inserting it. The agent sees the refusal. */
	void checkCashOut(UUID customerId, Instant now) {
		if (lockAndGetLeft(customerId, now).centavos() < 0) {
			throw new DailyLimitExceededException();
		}
	}

	/** The lock makes payments from different accounts of one user queue, so each sees the one before it. */
	private Money lockAndGetLeft(UUID userId, Instant now) {
		this.users.lock(userId);
		return leftOnDayOf(userId, now);
	}

	Status statusOf(UUID userId, Instant now) {
		return new Status(this.daily, notNegative(leftOnDayOf(userId, now)));
	}

	private Money leftOnDayOf(UUID userId, Instant now) {
		LocalDate day = ManilaTime.of(now).toLocalDate();
		Money sent = new Money(this.transactions.sumOfSpending(userId, ManilaTime.startOf(day),
				ManilaTime.startOf(day.plusDays(1))));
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
