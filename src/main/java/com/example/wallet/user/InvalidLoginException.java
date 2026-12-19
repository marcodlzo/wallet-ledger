package com.example.wallet.user;

/** Deliberately does not say whether the number or the password was wrong. */
public class InvalidLoginException extends RuntimeException {

	public InvalidLoginException() {
		super("The mobile number or password is incorrect");
	}

}
