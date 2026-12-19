package com.example.wallet.ledger;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, UUID> {

	Optional<LedgerTransaction> findByIdempotencyKey(String idempotencyKey);

	/**
	 * Claims the idempotency key. If another request holds the same key, PostgreSQL waits
	 * for it to finish: 0 rows if it committed, 1 row if it rolled back.
	 */
	@Modifying
	@Query(nativeQuery = true, value = """
			INSERT INTO ledger_transactions (id, type, amount, idempotency_key, request_fingerprint, created_at)
			VALUES (:id, :type, :amount, :idempotencyKey, :fingerprint, :createdAt)
			ON CONFLICT (idempotency_key) DO NOTHING
			""")
	int insertIfKeyIsNew(UUID id, String type, long amount, String idempotencyKey, String fingerprint,
			Instant createdAt);

}
