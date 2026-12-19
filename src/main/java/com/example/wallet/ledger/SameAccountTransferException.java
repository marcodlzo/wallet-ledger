package com.example.wallet.ledger;

public class SameAccountTransferException extends RuntimeException {

	public SameAccountTransferException() {
		super("The sender and the recipient must be different accounts");
	}

}
