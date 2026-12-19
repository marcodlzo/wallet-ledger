package com.example.wallet.ledger;

import java.util.UUID;

public class AlreadyReversedException extends RuntimeException {

	public AlreadyReversedException(UUID transactionId) {
		super("Transaction %s was already reversed".formatted(transactionId));
	}

}
