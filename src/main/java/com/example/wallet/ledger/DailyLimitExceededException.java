package com.example.wallet.ledger;

import com.example.wallet.money.Money;

public class DailyLimitExceededException extends RuntimeException {

	public DailyLimitExceededException(Money daily, Money remaining) {
		super("The daily limit is %s pesos. You can send %s more today".formatted(daily, remaining));
	}

}
