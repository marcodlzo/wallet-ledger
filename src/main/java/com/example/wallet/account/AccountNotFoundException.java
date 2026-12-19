package com.example.wallet.account;

import java.util.UUID;

public class AccountNotFoundException extends RuntimeException {

	public AccountNotFoundException(UUID accountId) {
		super("Account %s does not exist".formatted(accountId));
	}

}
