package com.example.wallet.ledger;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.example.wallet.ledger.LedgerTransactionRepository.TypeTotal;
import com.example.wallet.money.Money;
import org.springframework.stereotype.Component;

/** Adds up the cash that went through the hands of an agent, so they can count their drawer against it. */
@Component
class CashDrawer {

	private final LedgerTransactionRepository transactions;

	CashDrawer(LedgerTransactionRepository transactions) {
		this.transactions = transactions;
	}

	/** Totals of the day in the Philippines that contains this moment. */
	Totals totalsOn(UUID agentId, Instant moment) {
		LocalDate day = ManilaTime.of(moment).toLocalDate();
		Money received = new Money(0);
		Money paidOut = new Money(0);
		for (TypeTotal total : this.transactions.sumAtCounter(agentId, ManilaTime.startOf(day),
				ManilaTime.startOf(day.plusDays(1)))) {
			Money amount = new Money(total.getTotal());
			if (total.getType() == TransactionType.CASH_IN) {
				received = received.plus(amount);
			}
			else {
				paidOut = paidOut.plus(amount);
			}
		}
		return new Totals(received, paidOut, received.plus(paidOut.negated()));
	}

	/**
	 * @param paidOut cash-outs, and cash-ins that were taken back
	 * @param change how much more is in the drawer than when the day started. Negative if it is less.
	 */
	record Totals(Money received, Money paidOut, Money change) {
	}

}
