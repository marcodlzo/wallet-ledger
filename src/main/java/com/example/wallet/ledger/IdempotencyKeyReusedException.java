package com.example.wallet.ledger;

public class IdempotencyKeyReusedException extends RuntimeException {

	public IdempotencyKeyReusedException() {
		super("This idempotency key was already used for a different request");
	}

}
