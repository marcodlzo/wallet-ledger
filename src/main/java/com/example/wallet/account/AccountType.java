package com.example.wallet.account;

public enum AccountType {

	/** Belongs to a customer. Its balance can never be negative. */
	USER,

	/** Internal account that balances money entering the system. Never shown by the API. */
	SYSTEM

}
