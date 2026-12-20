package com.example.wallet.moneyrequest;

import java.util.UUID;

public class MoneyRequestNotFoundException extends RuntimeException {

	MoneyRequestNotFoundException(UUID requestId) {
		super("Money request %s does not exist".formatted(requestId));
	}

}
