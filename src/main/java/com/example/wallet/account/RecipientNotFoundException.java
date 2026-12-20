package com.example.wallet.account;

/** Does not say whether the number is unregistered or only has no account yet. */
public class RecipientNotFoundException extends RuntimeException {

	public RecipientNotFoundException() {
		super("No account can receive money at this mobile number");
	}

}
