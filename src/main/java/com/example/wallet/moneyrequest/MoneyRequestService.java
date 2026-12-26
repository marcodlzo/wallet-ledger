package com.example.wallet.moneyrequest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.wallet.account.AccountService;
import com.example.wallet.account.RecipientNotFoundException;
import com.example.wallet.ledger.IdempotencyKeyReusedException;
import com.example.wallet.ledger.LedgerService;
import com.example.wallet.ledger.Receipt;
import com.example.wallet.money.Money;
import com.example.wallet.moneyrequest.MoneyRequestRepository.RequestAndPerson;
import com.example.wallet.ratelimit.RateLimiter;
import com.example.wallet.user.User;
import com.example.wallet.user.UserService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class MoneyRequestService {

	private static final Duration LIFETIME = Duration.ofDays(7);

	/** Long enough to notice that a request was declined or expired. */
	private static final Duration LISTED_AFTER_END = Duration.ofDays(3);

	private static final Limit LISTED = Limit.of(50);

	private static final int REQUESTS = 20;

	private static final int REQUESTS_TO_ONE_PERSON = 5;

	private static final Duration REQUEST_WINDOW = Duration.ofDays(1);

	private final MoneyRequestRepository requests;

	private final BlockRepository blocks;

	private final AccountService accounts;

	private final UserService users;

	private final LedgerService ledger;

	private final RateLimiter limiter;

	private final TransactionTemplate transaction;

	MoneyRequestService(MoneyRequestRepository requests, BlockRepository blocks, AccountService accounts,
			UserService users, LedgerService ledger, RateLimiter limiter, TransactionTemplate transaction) {
		this.requests = requests;
		this.blocks = blocks;
		this.accounts = accounts;
		this.users = users;
		this.ledger = ledger;
		this.limiter = limiter;
		this.transaction = transaction;
	}

	/**
	 * The first limit stops someone from asking strangers until one of them pays, and the second
	 * from filling the page of one person. A retry counts for neither, because it asks nobody again.
	 * Not a transaction, because a rollback would erase the count.
	 * <p>
	 * Someone who was blocked gets the same answers as everyone else, and a request that nobody ever answers.
	 * @param accountId where the money should go
	 * @param note shown to both people, or null
	 */
	RequestDetails ask(UUID userId, String idempotencyKey, UUID accountId, String mobileNumber, Money amount,
			String note) {
		Optional<MoneyRequest> first = this.requests.findByRequesterIdAndIdempotencyKey(userId, idempotencyKey);
		if (first.isPresent()) {
			User asked = this.users.get(first.get().getPayerId());
			MoneyRequest retry = new MoneyRequest(userId, idempotencyKey, accountId, asked.getId(), amount, note,
					LIFETIME);
			if (asked.getMobileNumber().equals(mobileNumber) && first.get().asksForTheSameAs(retry)) {
				return RequestDetails.from(first.get(), asked, Instant.now());
			}
		}
		this.limiter.attempt("money-requests:" + userId, REQUESTS, REQUEST_WINDOW);
		if (first.isPresent()) {
			// Before looking up the number, so that a used key does not tell whether it exists.
			throw new IdempotencyKeyReusedException();
		}
		this.accounts.getOwnedBy(userId, accountId);
		User payer = findPayer(mobileNumber);
		if (payer.getId().equals(userId)) {
			throw new SelfRequestException();
		}
		this.limiter.attempt("money-requests:" + userId + ":" + payer.getId(), REQUESTS_TO_ONE_PERSON, REQUEST_WINDOW);
		MoneyRequest request = save(
				new MoneyRequest(userId, idempotencyKey, accountId, payer.getId(), amount, note, LIFETIME));
		return RequestDetails.from(request, payer, Instant.now());
	}

	RequestLists listFor(UUID userId) {
		Instant now = Instant.now();
		return new RequestLists(describe(this.requests.findOpenTo(userId, now, LISTED), now),
				describe(this.requests.findLatestBy(userId, now.minus(LISTED_AFTER_END), LISTED), now));
	}

	/** A request that this user can't pay looks missing, so nobody learns that it exists. */
	Receipt pay(UUID userId, String idempotencyKey, UUID requestId, UUID fromAccountId) {
		MoneyRequest request = this.requests.findReceived(requestId, userId)
			.orElseThrow(() -> new MoneyRequestNotFoundException(requestId));
		return this.ledger.payRequest(userId, idempotencyKey, requestId, fromAccountId, request.getAccountId(),
				request.getAmount(), request.getNote(), () -> {
					// The daily limit locks the user too. Everything locks accounts, then users, then its own rows.
					this.users.lock(userId);
					if (!close(requestId, MoneyRequest.Status.PAID)) {
						throw new RequestClosedException();
					}
				});
	}

	void decline(UUID userId, UUID requestId) {
		close(requestId, this.requests.findReceived(requestId, userId), MoneyRequest.Status.DECLINED);
	}

	void cancel(UUID userId, UUID requestId) {
		close(requestId, this.requests.findByIdAndRequesterId(requestId, userId), MoneyRequest.Status.CANCELLED);
	}

	/** Doing it twice is fine, because the first reply may have been lost. */
	private void close(UUID requestId, Optional<MoneyRequest> found, MoneyRequest.Status outcome) {
		MoneyRequest request = found.orElseThrow(() -> new MoneyRequestNotFoundException(requestId));
		if (request.statusAt(Instant.now()) != outcome) {
			this.transaction.executeWithoutResult((status) -> {
				// The same change may have been made since the request was read.
				if (!close(requestId, outcome) && this.requests.findStatus(requestId) != outcome) {
					throw new RequestClosedException();
				}
			});
		}
	}

	private boolean close(UUID requestId, MoneyRequest.Status outcome) {
		return this.requests.close(requestId, outcome, Instant.now()) == 1;
	}

	/** Someone without an account can't pay, and the agent of a counter has none. */
	private User findPayer(String mobileNumber) {
		return this.users.findByMobileNumber(mobileNumber)
			.filter((user) -> this.accounts.hasAccount(user.getId()))
			.orElseThrow(RecipientNotFoundException::new);
	}

	/** A retry that arrives while the first request is still being saved gets that one too. */
	private MoneyRequest save(MoneyRequest request) {
		try {
			return this.transaction.execute((status) -> saveOrWithhold(request));
		}
		catch (DataIntegrityViolationException ex) {
			MoneyRequest first = this.requests
				.findByRequesterIdAndIdempotencyKey(request.getRequesterId(), request.getIdempotencyKey())
				.orElseThrow(() -> ex);
			if (!first.asksForTheSameAs(request)) {
				throw new IdempotencyKeyReusedException();
			}
			return first;
		}
	}

	/** Stays withheld after the block ends. Otherwise old requests would all arrive at once. */
	private MoneyRequest saveOrWithhold(MoneyRequest request) {
		// A block takes the same lock, so it can't be added between the check and the end of this transaction.
		this.users.lock(request.getPayerId());
		if (this.blocks.existsByBlockerIdAndBlockedId(request.getPayerId(), request.getRequesterId())) {
			request.withhold();
		}
		return this.requests.saveAndFlush(request);
	}

	private static List<RequestDetails> describe(List<RequestAndPerson> found, Instant now) {
		return found.stream().map((row) -> RequestDetails.from(row.request(), row.person(), now)).toList();
	}

	/** @param person masked name of the other person */
	record RequestDetails(UUID id, String person, Money amount, String note, MoneyRequest.Status status,
			Instant createdAt, Instant expiresAt) {

		static RequestDetails from(MoneyRequest request, User person, Instant now) {
			return new RequestDetails(request.getId(), person.maskedName(), request.getAmount(), request.getNote(),
					request.statusAt(now), request.getCreatedAt(), request.getExpiresAt());
		}

	}

	/**
	 * @param toYou what others ask from this user, as long as it can be paid
	 * @param byYou what this user asked for, also for a few days after it was paid, declined or expired
	 */
	record RequestLists(List<RequestDetails> toYou, List<RequestDetails> byYou) {
	}

}
