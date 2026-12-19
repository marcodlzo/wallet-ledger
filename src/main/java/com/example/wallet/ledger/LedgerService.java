package com.example.wallet.ledger;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.example.wallet.account.Account;
import com.example.wallet.account.AccountNotFoundException;
import com.example.wallet.account.AccountRepository;
import com.example.wallet.account.AccountType;
import com.example.wallet.money.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {

	/** Created by the first database migration. */
	public static final UUID CASH_IN_ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000001");

	private final AccountRepository accounts;

	private final LedgerTransactionRepository transactions;

	private final LedgerEntryRepository entries;

	private final DailyLimit dailyLimit;

	LedgerService(AccountRepository accounts, LedgerTransactionRepository transactions, LedgerEntryRepository entries,
			DailyLimit dailyLimit) {
		this.accounts = accounts;
		this.transactions = transactions;
		this.entries = entries;
		this.dailyLimit = dailyLimit;
	}

	@Transactional
	public Receipt cashIn(UUID agentId, String idempotencyKey, UUID accountId, Money amount) {
		return post(TransactionType.CASH_IN, agentId, idempotencyKey, CASH_IN_ACCOUNT, accountId, amount, null);
	}

	/** @param note shown to both people, or null */
	@Transactional
	public Receipt transfer(UUID userId, String idempotencyKey, UUID from, UUID to, Money amount, String note) {
		if (from.equals(to)) {
			throw new SameAccountTransferException();
		}
		return post(TransactionType.TRANSFER, userId, idempotencyKey, from, to, amount, note);
	}

	/**
	 * Everything here is one database transaction. If any step fails, the claim on the
	 * idempotency key is rolled back too, so the client can retry with the same key.
	 */
	private Receipt post(TransactionType type, UUID requestedBy, String idempotencyKey, UUID from, UUID to,
			Money amount, String note) {
		UUID transactionId = UUID.randomUUID();
		Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		String fingerprint = "%s:%s:%s:%d".formatted(type, from, to, amount.centavos())
				+ ((note != null) ? ":" + note : "");

		int inserted = this.transactions.insertIfKeyIsNew(transactionId, type.name(), amount.centavos(),
				requestedBy, idempotencyKey, fingerprint, note, createdAt);
		if (inserted == 0) {
			return replay(requestedBy, idempotencyKey, fingerprint);
		}

		List<Account> locked = this.accounts.findAllForUpdate(List.of(from, to));
		Account source = find(locked, from);
		Account target = find(locked, to);
		if (type == TransactionType.TRANSFER && !source.isOwnedBy(requestedBy)) {
			throw new AccountNotFoundException(from);
		}
		if (target.getType() == AccountType.SYSTEM) {
			throw new AccountNotFoundException(to);
		}
		if (!source.canPay(amount)) {
			throw new InsufficientFundsException(from);
		}
		if (type == TransactionType.TRANSFER) {
			this.dailyLimit.check(requestedBy, amount, createdAt);
		}

		LedgerTransaction transaction = this.transactions.getReferenceById(transactionId);
		Money debit = amount.negated();
		this.entries.save(new LedgerEntry(transaction, from, debit, source.apply(debit)));
		this.entries.save(new LedgerEntry(transaction, to, amount, target.apply(amount)));
		return new Receipt(transactionId, type, amount, createdAt);
	}

	private Receipt replay(UUID requestedBy, String idempotencyKey, String fingerprint) {
		LedgerTransaction original = this.transactions.findByRequestedByAndIdempotencyKey(requestedBy, idempotencyKey)
			.orElseThrow();
		if (!original.wasCreatedBy(fingerprint)) {
			throw new IdempotencyKeyReusedException();
		}
		return original.toReceipt();
	}

	private static Account find(List<Account> locked, UUID accountId) {
		return locked.stream()
			.filter((account) -> account.getId().equals(accountId))
			.findFirst()
			.orElseThrow(() -> new AccountNotFoundException(accountId));
	}

}
