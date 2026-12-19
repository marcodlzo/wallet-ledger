package com.example.wallet.cashout;

/** Does not say what is wrong, so it helps nobody who is guessing. */
public class CodeNotAcceptedException extends RuntimeException {

	public CodeNotAcceptedException() {
		super("This code is wrong, expired or already used");
	}

}
