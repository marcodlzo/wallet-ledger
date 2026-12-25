package com.example.wallet.cashout;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.example.wallet.account.Account;
import com.example.wallet.account.AccountService;
import com.example.wallet.ledger.Consent;
import com.example.wallet.ledger.InsufficientFundsException;
import com.example.wallet.ledger.LedgerService;
import com.example.wallet.ledger.Receipt;
import com.example.wallet.money.Money;
import com.example.wallet.ratelimit.RateLimiter;
import com.example.wallet.security.Sha256;
import com.example.wallet.user.LoginsRevoked;
import com.example.wallet.user.User;
import com.example.wallet.user.UserService;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@EnableConfigurationProperties(CashOutLimitProperties.class)
class CashOutService {

	private static final Log logger = LogFactory.getLog(CashOutService.class);

	private static final Duration CODE_LIFETIME = Duration.ofMinutes(10);

	private static final Duration NEW_CODE_WINDOW = Duration.ofMinutes(15);

	private static final int CODE_ATTEMPTS = 5;

	private static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(15);

	private final SecureRandom random = new SecureRandom();

	private final CashOutCodeRepository codes;

	private final AccountService accounts;

	private final UserService users;

	private final LedgerService ledger;

	private final RateLimiter limiter;

	private final TransactionTemplate transaction;

	private final int newCodes;

	CashOutService(CashOutCodeRepository codes, AccountService accounts, UserService users, LedgerService ledger,
			RateLimiter limiter, TransactionTemplate transaction, CashOutLimitProperties limits) {
		this.codes = codes;
		this.accounts = accounts;
		this.users = users;
		this.ledger = ledger;
		this.limiter = limiter;
		this.transaction = transaction;
		this.newCodes = limits.cashOutCodes();
	}

	NewCode createCode(UUID userId, UUID sessionId, UUID accountId, Money amount) {
		this.limiter.attempt("cash-out-codes:" + userId, this.newCodes, NEW_CODE_WINDOW);
		return this.transaction.execute((status) -> replaceCode(userId, sessionId, accountId, amount));
	}

	/** The balance is checked again when the cash is paid out. Checking it here saves a trip to the counter. */
	private NewCode replaceCode(UUID userId, UUID sessionId, UUID accountId, Money amount) {
		Account account = this.accounts.getOwnedBy(userId, accountId);
		if (!account.canPay(amount)) {
			throw new InsufficientFundsException(accountId);
		}
		// Two requests at once would not see the code of each other, and both codes would work.
		this.users.lockWhileLoggedIn(userId, sessionId);
		this.codes.expireAllOf(userId, Instant.now());
		String code = "%06d".formatted(this.random.nextInt(1_000_000));
		CashOutCode saved = this.codes
			.save(new CashOutCode(userId, accountId, hash(userId, code), amount, CODE_LIFETIME));
		return new NewCode(saved.getId(), code, amount, saved.getExpiresAt());
	}

	Optional<CashOutCode.Status> statusOf(UUID codeId, UUID userId) {
		return this.codes.findByIdAndUserId(codeId, userId).map((code) -> code.statusAt(Instant.now()));
	}

	/** Also finds a code from another login of the user, because the owner may not know about it. */
	Optional<OpenCode> findOpenCode(UUID userId) {
		return this.codes
			.findFirstByUserIdAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(userId, Instant.now())
			.map((code) -> new OpenCode(code.getId(), code.getAmount(), code.getExpiresAt()));
	}

	void cancelCode(UUID userId) {
		this.transaction.executeWithoutResult((status) -> this.codes.expireAllOf(userId, Instant.now()));
	}

	/**
	 * A code from a stolen login would otherwise still pay out cash. This runs in the transaction
	 * that ends the logins, so either both happen or neither does.
	 */
	@EventListener
	void cancelCodeOf(LoginsRevoked revoked) {
		cancelCode(revoked.userId());
	}

	/** Only 5 attempts for each customer, so a code of 6 digits can't be found by guessing. */
	PaidOut cashOut(UUID agentId, String idempotencyKey, String mobileNumber, String code) {
		String attemptKey = "cash-out:" + mobileNumber;
		this.limiter.attempt(attemptKey, CODE_ATTEMPTS, ATTEMPT_WINDOW);
		User customer = this.users.findByMobileNumber(mobileNumber).orElseThrow(CodeNotAcceptedException::new);
		CashOutCode consent = this.codes
			.findFirstByUserIdAndCodeHashOrderByCreatedAtDesc(customer.getId(), hash(customer.getId(), code))
			.orElseThrow(CodeNotAcceptedException::new);
		AtomicBoolean used = new AtomicBoolean();
		Receipt receipt = this.ledger.cashOut(agentId, idempotencyKey, customer.getId(), consent.getAccountId(),
				consent.getAmount(), new Consent(consent.getId(), consent.getCreatedAt()), () -> {
					use(consent, customer.getId());
					used.set(true);
				});
		// The retry of an old cash-out uses no code. If it reset the count, guessing would never end.
		if (used.get()) {
			this.limiter.reset(attemptKey);
		}
		return new PaidOut(receipt.transactionId(), customer.maskedName(), receipt.amount(), receipt.createdAt());
	}

	/** Keeps them for a day, so that the retry of a cash-out still gets its receipt. The ledger keeps the cash-out. */
	@Scheduled(cron = "0 45 3 * * *", zone = "Asia/Manila")
	void deleteOldCodes() {
		Instant yesterday = Instant.now().minus(Duration.ofDays(1));
		Integer deleted = this.transaction.execute((status) -> this.codes.deleteExpiredBefore(yesterday));
		logger.info("Deleted " + deleted + " old cash-out codes");
	}

	/**
	 * Locks the user before the code, like a request for a new code does. In the other order,
	 * each of the two could hold what the other one waits for.
	 */
	private void use(CashOutCode consent, UUID customerId) {
		this.users.lock(customerId);
		if (this.codes.use(consent.getId(), Instant.now()) == 0) {
			throw new CodeNotAcceptedException();
		}
	}

	/**
	 * Keeps codes out of backups and database tools. It would not stop someone with the
	 * database from trying all codes, but a code is worthless after 10 minutes.
	 */
	private static String hash(UUID userId, String code) {
		return Sha256.hex(userId + ":" + code);
	}

	record NewCode(UUID id, String code, Money amount, Instant expiresAt) {
	}

	/** Without the digits: only their hash is stored. */
	record OpenCode(UUID id, Money amount, Instant expiresAt) {
	}

	/** @param customer masked name */
	record PaidOut(UUID transactionId, String customer, Money amount, Instant createdAt) {
	}

}
