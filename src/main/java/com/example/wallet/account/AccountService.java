package com.example.wallet.account;

import java.util.List;
import java.util.UUID;

import com.example.wallet.user.UserService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

	private final AccountRepository accounts;

	private final UserService users;

	AccountService(AccountRepository accounts, UserService users) {
		this.accounts = accounts;
		this.users = users;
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

	/** Payments to a mobile number go to the first account that person opened. */
	@Transactional(readOnly = true)
	Recipient findRecipient(String mobileNumber) {
		return this.users.findByMobileNumber(mobileNumber)
			.flatMap((user) -> this.accounts.findFirstByOwnerIdOrderByCreatedAt(user.getId())
				.map((account) -> new Recipient(account.getId(), user.maskedName())))
			.orElseThrow(RecipientNotFoundException::new);
	}

	/** @param name masked, because any logged-in user can look up any number */
	record Recipient(UUID accountId, String name) {
	}

}
