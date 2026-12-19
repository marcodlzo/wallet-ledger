package com.example.wallet.ledger;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, UUID> {

	Optional<LedgerTransaction> findByRequestedByAndIdempotencyKey(UUID requestedBy, String idempotencyKey);

	/**
	 * Claims the idempotency key for this user. If another request holds it, PostgreSQL waits
	 * for it to finish: 0 rows if it committed, 1 row if it rolled back. Also returns 0 rows
	 * if the transaction to reverse was already reversed.
	 */
	@Modifying
	@Query(nativeQuery = true, value = """
			INSERT INTO ledger_transactions (id, type, amount, requested_by, idempotency_key,
			                                 request_fingerprint, note, reverses, customer_id, created_at)
			VALUES (:id, :type, :amount, :requestedBy, :idempotencyKey, :fingerprint, :note,
			        cast(:reverses AS uuid), cast(:customerId AS uuid), :createdAt)
			ON CONFLICT DO NOTHING
			""")
	int insertIfKeyIsNew(UUID id, String type, long amount, UUID requestedBy, String idempotencyKey,
			String fingerprint, String note, String reverses, String customerId, Instant createdAt);

	Optional<LedgerTransaction> findByIdAndRequestedByAndType(UUID id, UUID requestedBy, TransactionType type);

	/**
	 * Not a plain FOR UPDATE: the insert above already shares a lock on this row through its
	 * foreign key, so two transfers would each wait for the other to let go.
	 */
	@Query(nativeQuery = true, value = "SELECT 1 FROM users WHERE id = :userId FOR NO KEY UPDATE")
	int lockSender(UUID userId);

	/** Transfers by this user, and cash paid out to them by an agent. */
	@Query("""
			select coalesce(sum(t.amount), 0) from LedgerTransaction t
			where t.createdAt >= :start and ((t.type = TRANSFER and t.requestedBy = :userId)
			                              or (t.type = CASH_OUT and t.customerId = :userId))
			""")
	long sumOfSpendingSince(UUID userId, Instant start);

}
