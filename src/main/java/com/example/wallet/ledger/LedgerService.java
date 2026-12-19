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

	LedgerService(AccountRepository accounts, LedgerTransactionRepository transactions,
			LedgerEntryRepository entries) {
		this.accounts = accounts;
		this.transactions = transactions;
		this.entries = entries;
	}

	@Transactional
	public Receipt cashIn(String idempotencyKey, UUID accountId, Money amount) {
		return post(TransactionType.CASH_IN, idempotencyKey, CASH_IN_ACCOUNT, AccountType.SYSTEM, accountId, amount);
	}

	@Transactional
	public Receipt transfer(String idempotencyKey, UUID from, UUID to, Money amount) {
		if (from.equals(to)) {
			throw new SameAccountTransferException();
		}
		return post(TransactionType.TRANSFER, idempotencyKey, from, AccountType.USER, to, amount);
	}

	/**
	 * Everything here is one database transaction. If any step fails, the claim on the
	 * idempotency key is rolled back too, so the client can retry with the same key.
	 */
	private Receipt post(TransactionType type, String idempotencyKey, UUID from, AccountType fromType, UUID to,
			Money amount) {
		UUID transactionId = UUID.randomUUID();
		Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		String fingerprint = "%s:%s:%s:%d".formatted(type, from, to, amount.centavos());

		int inserted = this.transactions.insertIfKeyIsNew(transactionId, type.name(), amount.centavos(),
				idempotencyKey, fingerprint, createdAt);
		if (inserted == 0) {
			return replay(idempotencyKey, fingerprint);
		}

		List<Account> locked = this.accounts.findAllForUpdate(List.of(from, to));
		Account source = find(locked, from, fromType);
		Account target = find(locked, to, AccountType.USER);
		if (!source.canPay(amount)) {
			throw new InsufficientFundsException(from);
		}

		LedgerTransaction transaction = this.transactions.getReferenceById(transactionId);
		Money debit = amount.negated();
		this.entries.save(new LedgerEntry(transaction, from, debit, source.apply(debit)));
		this.entries.save(new LedgerEntry(transaction, to, amount, target.apply(amount)));
		return new Receipt(transactionId, type, amount, createdAt);
	}

	private Receipt replay(String idempotencyKey, String fingerprint) {
		LedgerTransaction original = this.transactions.findByIdempotencyKey(idempotencyKey).orElseThrow();
		if (!original.wasCreatedBy(fingerprint)) {
			throw new IdempotencyKeyReusedException();
		}
		return original.toReceipt();
	}

	private static Account find(List<Account> locked, UUID accountId, AccountType type) {
		return locked.stream()
			.filter((account) -> account.getId().equals(accountId) && account.getType() == type)
			.findFirst()
			.orElseThrow(() -> new AccountNotFoundException(accountId));
	}

}
