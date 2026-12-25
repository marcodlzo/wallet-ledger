package com.example.wallet.account;

public class TooManyAccountsException extends RuntimeException {

	public TooManyAccountsException(int most) {
		super("You already have %d accounts, and can't open more".formatted(most));
	}

}
