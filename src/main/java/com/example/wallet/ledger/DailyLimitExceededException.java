package com.example.wallet.ledger;

import com.example.wallet.money.Money;

public class DailyLimitExceededException extends RuntimeException {

	public DailyLimitExceededException(Money daily, Money remaining) {
		super("The daily limit is %s pesos. You can send %s more today".formatted(daily, remaining));
	}

	/** For the agent of a cash-out. How much the customer can still spend is private. */
	DailyLimitExceededException() {
		super("This is more than the customer can still take out today");
	}

}
