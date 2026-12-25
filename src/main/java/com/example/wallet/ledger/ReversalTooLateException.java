package com.example.wallet.ledger;

import java.time.Duration;

public class ReversalTooLateException extends RuntimeException {

	public ReversalTooLateException(Duration period) {
		super("A cash-in can only be reversed in the first %d minutes".formatted(period.toMinutes()));
	}

}
