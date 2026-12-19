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
	 * for it to finish: 0 rows if it committed, 1 row if it rolled back.
	 */
	@Modifying
	@Query(nativeQuery = true, value = """
			INSERT INTO ledger_transactions (id, type, amount, requested_by, idempotency_key,
			                                 request_fingerprint, note, created_at)
			VALUES (:id, :type, :amount, :requestedBy, :idempotencyKey, :fingerprint, :note, :createdAt)
			ON CONFLICT (requested_by, idempotency_key) DO NOTHING
			""")
	int insertIfKeyIsNew(UUID id, String type, long amount, UUID requestedBy, String idempotencyKey,
			String fingerprint, String note, Instant createdAt);

}
