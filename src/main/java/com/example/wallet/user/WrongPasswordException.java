package com.example.wallet.user;

public class WrongPasswordException extends RuntimeException {

	WrongPasswordException() {
		super("The current password is incorrect");
	}

}
