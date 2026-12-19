package com.example.wallet.ledger;

import java.time.Instant;
import java.util.UUID;

import com.example.wallet.money.Money;

/** Proof that a ledger transaction was recorded. */
public record Receipt(UUID transactionId, TransactionType type, Money amount, Instant createdAt) {

}
