package com.example.wallet.ledger;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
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
			                                 request_fingerprint, note, reverses, customer_id, pays_request, created_at)
			VALUES (:id, :type, :amount, :requestedBy, :idempotencyKey, :fingerprint, :note,
			        cast(:reverses AS uuid), cast(:customerId AS uuid), :paysRequest, :createdAt)
			ON CONFLICT DO NOTHING
			""")
	int insertIfKeyIsNew(UUID id, String type, long amount, UUID requestedBy, String idempotencyKey,
			String fingerprint, String note, String reverses, String customerId, boolean paysRequest,
			Instant createdAt);

	Optional<LedgerTransaction> findByIdAndRequestedByAndType(UUID id, UUID requestedBy, TransactionType type);

	Optional<LedgerTransaction> findByIdAndRequestedByAndTypeIn(UUID id, UUID requestedBy,
			Collection<TransactionType> types);

	/** Transfers by this user, and cash paid out to them by an agent, from start until just before end. */
	@Query("""
			select coalesce(sum(t.amount), 0) from LedgerTransaction t
			where t.createdAt >= :start and t.createdAt < :end
			      and ((t.type = TRANSFER and t.requestedBy = :userId)
			           or (t.type = CASH_OUT and t.customerId = :userId))
			""")
	long sumOfSpending(UUID userId, Instant start, Instant end);

	/** What an agent took in and paid out, from start until just before end. */
	@Query("""
			select t.type as type, sum(t.amount) as total from LedgerTransaction t
			where t.requestedBy = :agentId and t.type in (CASH_IN, CASH_OUT, REVERSAL)
			      and t.createdAt >= :start and t.createdAt < :end
			group by t.type
			""")
	List<TypeTotal> sumAtCounter(UUID agentId, Instant start, Instant end);

	interface TypeTotal {

		TransactionType getType();

		long getTotal();

	}

}
