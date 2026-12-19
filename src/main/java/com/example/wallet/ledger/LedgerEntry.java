package com.example.wallet.ledger;

import java.util.UUID;

import com.example.wallet.money.Money;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** One side of a transaction. Positive means money in, negative means money out. */
@Entity
@Immutable
@Table(name = "ledger_entries")
class LedgerEntry {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	private LedgerTransaction transaction;

	private UUID accountId;

	private long amount;

	private long balanceAfter;

	protected LedgerEntry() {
	}

	LedgerEntry(LedgerTransaction transaction, UUID accountId, Money amount, Money balanceAfter) {
		this.transaction = transaction;
		this.accountId = accountId;
		this.amount = amount.centavos();
		this.balanceAfter = balanceAfter.centavos();
	}

	LedgerTransaction getTransaction() {
		return this.transaction;
	}

	Money getAmount() {
		return new Money(this.amount);
	}

	Money getBalanceAfter() {
		return new Money(this.balanceAfter);
	}

}
