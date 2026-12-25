package com.example.wallet.user;

public class LoginEndedException extends RuntimeException {

	LoginEndedException() {
		super("This login has ended. Log in again");
	}

}
