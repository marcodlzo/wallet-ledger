package com.example.wallet.user;

/** The message never contains the password, because answers and logs are not secret. */
public class WeakPasswordException extends RuntimeException {

	WeakPasswordException() {
		super("This password is too easy to guess. Choose one that is not common and does not contain "
				+ "your mobile number. A few random words work well.");
	}

}
