package com.example.wallet.ledger;

public enum TransactionType {

	CASH_IN, TRANSFER,

	/** Takes back a cash-in that was wrong. */
	REVERSAL,

	CASH_OUT

}
