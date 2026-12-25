package com.example.wallet.account;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.example.wallet.ratelimit.RateLimiter;
import com.example.wallet.user.UserService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

	/** Far more than anyone needs. Without it, one login could fill the database, and the list of accounts. */
	private static final int MOST_ACCOUNTS = 100;

	private static final int LOOKUPS = 30;

	private static final Duration LOOKUP_WINDOW = Duration.ofMinutes(10);

	private final AccountRepository accounts;

	private final UserService users;

	private final RateLimiter limiter;

	AccountService(AccountRepository accounts, UserService users, RateLimiter limiter) {
		this.accounts = accounts;
		this.users = users;
		this.limiter = limiter;
	}

	/** The lock makes one user's requests queue, so two at once can't both open the last account. */
	@Transactional
	public Account open(UUID ownerId) {
		this.users.lock(ownerId);
		if (this.accounts.countByOwnerId(ownerId) >= MOST_ACCOUNTS) {
			throw new TooManyAccountsException(MOST_ACCOUNTS);
		}
		return this.accounts.save(new Account(ownerId));
	}

	@Transactional(readOnly = true)
	public List<Account> listOwnedBy(UUID ownerId) {
		return this.accounts.findByOwnerIdOrderByCreatedAt(ownerId);
	}

	@Transactional(readOnly = true)
	public boolean hasAccount(UUID ownerId) {
		return this.accounts.existsByOwnerId(ownerId);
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

	/**
	 * Payments to a mobile number go to the first account that person opened. The limit is far
	 * above normal use, but stops someone from collecting the numbers that have a wallet.
	 */
	Recipient findRecipient(UUID requestedBy, String mobileNumber) {
		this.limiter.attempt("lookup:" + requestedBy, LOOKUPS, LOOKUP_WINDOW);
		return this.users.findByMobileNumber(mobileNumber)
			.flatMap((user) -> this.accounts.findFirstByOwnerIdOrderByCreatedAt(user.getId())
				.map((account) -> new Recipient(account.getId(), user.maskedName())))
			.orElseThrow(RecipientNotFoundException::new);
	}

	/** @param name masked, because any logged-in user can look up any number */
	record Recipient(UUID accountId, String name) {
	}

}
