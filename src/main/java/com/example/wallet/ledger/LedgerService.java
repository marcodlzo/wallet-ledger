package com.example.wallet.ledger;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.example.wallet.account.Account;
import com.example.wallet.account.AccountNotFoundException;
import com.example.wallet.account.AccountRepository;
import com.example.wallet.account.AccountType;
import com.example.wallet.money.Money;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {

	/** The first of the {@link CashAccounts}, and the only one before they were split. */
	public static final UUID CASH_ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000001");

	/** Short, so that the customer is probably still at the counter and notices when money is taken back. */
	private static final Duration REVERSAL_PERIOD = Duration.ofMinutes(15);

	private final AccountRepository accounts;

	private final LedgerTransactionRepository transactions;

	private final LedgerEntryRepository entries;

	private final DailyLimit dailyLimit;

	private final ApplicationEventPublisher events;

	LedgerService(AccountRepository accounts, LedgerTransactionRepository transactions, LedgerEntryRepository entries,
			DailyLimit dailyLimit, ApplicationEventPublisher events) {
		this.accounts = accounts;
		this.transactions = transactions;
		this.entries = entries;
		this.dailyLimit = dailyLimit;
		this.events = events;
	}

	@Transactional
	public Receipt cashIn(UUID agentId, String idempotencyKey, UUID accountId, Money amount) {
		return post(Posting.cashIn(agentId, idempotencyKey, accountId, amount), (source, target, now) -> requireCustomer(target));
	}

	/** @param note shown to both people, or null */
	@Transactional
	public Receipt transfer(UUID userId, String idempotencyKey, UUID from, UUID to, Money amount, String note) {
		return transfer(Posting.transfer(userId, idempotencyKey, from, to, amount, note, null), () -> {
		});
	}

	/**
	 * A transfer that the recipient asked for.
	 * @param requestId part of what the idempotency key stands for, so one key can't pay two requests
	 * @param closeRequest marks the request as paid, or throws if it is no longer open. It runs in
	 * the same transaction, so a refused payment leaves the request open.
	 */
	@Transactional
	public Receipt payRequest(UUID userId, String idempotencyKey, UUID requestId, UUID from, UUID to, Money amount,
			String note, Runnable closeRequest) {
		return transfer(Posting.transfer(userId, idempotencyKey, from, to, amount, note, requestId), closeRequest);
	}

	private Receipt transfer(Posting posting, Runnable closeRequest) {
		if (posting.from().equals(posting.to())) {
			throw new SameAccountTransferException();
		}
		return post(posting, (source, target, now) -> {
			if (!source.isOwnedBy(posting.requestedBy())) {
				throw new AccountNotFoundException(posting.from());
			}
			requireCustomer(target);
			closeRequest.run();
			requireFunds(source, posting.amount());
			this.dailyLimit.checkTransfer(posting.requestedBy(), posting.amount(), now);
		});
	}

	/** For a cash-in of the wrong amount, or to the wrong customer. Works until the customer spends the money. */
	@Transactional
	public Receipt reverseCashIn(UUID agentId, String idempotencyKey, UUID cashInId) {
		LedgerTransaction cashIn = this.transactions
			.findByIdAndRequestedByAndType(cashInId, agentId, TransactionType.CASH_IN)
			.orElseThrow(() -> new CashInNotFoundException(cashInId));
		UUID customerAccount = this.entries.findReceivingAccount(cashInId);
		UUID cashAccount = this.entries.findPayingAccount(cashInId);
		Posting reversal = Posting.reversal(agentId, idempotencyKey, customerAccount, cashAccount, cashIn);
		return post(reversal, (source, target, now) -> {
			if (!isInTimeToReverse(cashIn.getCreatedAt(), now)) {
				throw new ReversalTooLateException(REVERSAL_PERIOD);
			}
			requireFunds(source, cashIn.getAmount());
		});
	}

	static boolean isInTimeToReverse(Instant createdAt, Instant now) {
		return !createdAt.isBefore(now.minus(REVERSAL_PERIOD));
	}

	/**
	 * @param consent part of what the idempotency key stands for, so one key can't pay out two codes
	 * @param useCode uses up the consent of the customer, or throws. It runs in the same
	 * transaction, so a refused cash-out does not use it up.
	 */
	@Transactional
	public Receipt cashOut(UUID agentId, String idempotencyKey, UUID customerId, UUID accountId, Money amount,
			Consent consent, Runnable useCode) {
		Posting cashOut = Posting.cashOut(agentId, idempotencyKey, customerId, accountId, amount, consent);
		return post(cashOut, (source, target, now) -> {
			useCode.run();
			requireFunds(source, amount);
			this.dailyLimit.checkCashOut(customerId, now);
		});
	}

	/**
	 * Everything here is one database transaction. If any step fails, the claim on the
	 * idempotency key is rolled back too, so the client can retry with the same key.
	 */
	private Receipt post(Posting posting, Rules rules) {
		UUID transactionId = UUID.randomUUID();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Money amount = posting.amount();

		int inserted = this.transactions.insertIfKeyIsNew(transactionId, posting.type().name(), amount.centavos(),
				posting.requestedBy(), posting.idempotencyKey(), posting.fingerprint(), posting.note(),
				Objects.toString(posting.reverses(), null), Objects.toString(posting.customerId(), null),
				posting.moneyRequestId() != null, now);
		if (inserted == 0) {
			return replay(posting);
		}

		List<Account> locked = this.accounts.findAllForUpdate(List.of(posting.from(), posting.to()));
		Account source = find(locked, posting.from());
		Account target = find(locked, posting.to());
		rules.check(source, target, now);

		LedgerTransaction transaction = this.transactions.getReferenceById(transactionId);
		Money debit = amount.negated();
		this.entries.save(new LedgerEntry(transaction, posting.from(), debit, source.apply(debit)));
		this.entries.save(new LedgerEntry(transaction, posting.to(), amount, target.apply(amount)));
		Receipt receipt = new Receipt(transactionId, posting.type(), amount, now);
		this.events.publishEvent(receipt);
		return receipt;
	}

	private Receipt replay(Posting posting) {
		LedgerTransaction original = this.transactions
			.findByRequestedByAndIdempotencyKey(posting.requestedBy(), posting.idempotencyKey())
			.orElseThrow(() -> new AlreadyReversedException(posting.reverses()));
		if (!posting.isRetryOf(original)) {
			throw new IdempotencyKeyReusedException();
		}
		return original.toReceipt();
	}

	/** Internal accounts look missing, like the accounts of other users. */
	private static void requireCustomer(Account account) {
		if (account.getType() == AccountType.SYSTEM) {
			throw new AccountNotFoundException(account.getId());
		}
	}

	private static void requireFunds(Account account, Money amount) {
		if (!account.canPay(amount)) {
			throw new InsufficientFundsException(account.getId());
		}
	}

	private static Account find(List<Account> locked, UUID accountId) {
		return locked.stream()
			.filter((account) -> account.getId().equals(accountId))
			.findFirst()
			.orElseThrow(() -> new AccountNotFoundException(accountId));
	}

	/** Checks one kind of transaction while both accounts are locked. */
	private interface Rules {

		void check(Account source, Account target, Instant now);

	}

}
