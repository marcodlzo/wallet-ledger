package com.example.wallet.account;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.example.wallet.money.Money;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "accounts")
public class Account {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	/** Null only for system accounts. */
	private UUID ownerId;

	@Enumerated(EnumType.STRING)
	private AccountType type;

	private long balance;

	private Instant createdAt;

	protected Account() {
	}

	Account(UUID ownerId) {
		this.ownerId = ownerId;
		this.type = AccountType.USER;
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	public boolean isOwnedBy(UUID userId) {
		return userId.equals(this.ownerId);
	}

	public boolean canPay(Money amount) {
		return this.type == AccountType.SYSTEM || this.balance >= amount.centavos();
	}

	/** Adds a signed change and returns the new balance. The caller must hold the row lock. */
	public Money apply(Money change) {
		Money newBalance = getBalance().plus(change);
		this.balance = newBalance.centavos();
		return newBalance;
	}

	public UUID getId() {
		return this.id;
	}

	public AccountType getType() {
		return this.type;
	}

	public Money getBalance() {
		return new Money(this.balance);
	}

	public Instant getCreatedAt() {
		return this.createdAt;
	}

}
