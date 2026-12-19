package com.example.wallet.account;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

	private final AccountRepository accounts;

	AccountService(AccountRepository accounts) {
		this.accounts = accounts;
	}

	@Transactional
	public Account open(String ownerName) {
		return this.accounts.save(new Account(ownerName.strip()));
	}

	@Transactional(readOnly = true)
	public Account getUserAccount(UUID accountId) {
		return this.accounts.findByIdAndType(accountId, AccountType.USER)
			.orElseThrow(() -> new AccountNotFoundException(accountId));
	}

}
