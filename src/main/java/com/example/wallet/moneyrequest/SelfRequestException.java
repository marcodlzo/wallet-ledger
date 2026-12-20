package com.example.wallet.moneyrequest;

public class SelfRequestException extends RuntimeException {

	SelfRequestException() {
		super("You can't ask yourself for money");
	}

}
