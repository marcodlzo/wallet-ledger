package com.example.wallet.user;

public class MobileNumberTakenException extends RuntimeException {

	public MobileNumberTakenException(Throwable cause) {
		super("This mobile number is already registered", cause);
	}

}
