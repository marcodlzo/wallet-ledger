package com.example.wallet.ledger;

import java.util.UUID;

public class CashInNotFoundException extends RuntimeException {

	public CashInNotFoundException(UUID transactionId) {
		super("You did not post a cash-in with the reference %s".formatted(transactionId));
	}

}
