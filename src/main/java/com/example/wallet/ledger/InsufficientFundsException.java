package com.example.wallet.ledger;

import java.util.UUID;

public class InsufficientFundsException extends RuntimeException {

	public InsufficientFundsException(UUID accountId) {
		super("Account %s does not have enough balance".formatted(accountId));
	}

}
