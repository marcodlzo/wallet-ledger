package com.example.wallet.moneyrequest;

public class RequestClosedException extends RuntimeException {

	RequestClosedException() {
		super("This request was already paid, declined or cancelled, or it has expired");
	}

}
