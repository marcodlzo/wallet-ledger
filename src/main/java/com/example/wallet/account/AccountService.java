package com.example.wallet.account;

import java.util.List;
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
	public Account open(UUID ownerId) {
		return this.accounts.save(new Account(ownerId));
	}

	@Transactional(readOnly = true)
	public List<Account> listOwnedBy(UUID ownerId) {
		return this.accounts.findByOwnerIdOrderByCreatedAt(ownerId);
	}

	/**
	 * An account of another user is reported as missing, not as forbidden. Otherwise the
	 * response would confirm that the account exists.
	 */
	@Transactional(readOnly = true)
	public Account getOwnedBy(UUID ownerId, UUID accountId) {
		return this.accounts.findByIdAndOwnerId(accountId, ownerId)
			.orElseThrow(() -> new AccountNotFoundException(accountId));
	}

}
