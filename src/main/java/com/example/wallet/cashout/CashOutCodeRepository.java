package com.example.wallet.cashout;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface CashOutCodeRepository extends JpaRepository<CashOutCode, UUID> {

	/** Also finds used codes, so that the retry of a successful cash-out gets its receipt again. */
	Optional<CashOutCode> findFirstByUserIdAndCodeHashOrderByCreatedAtDesc(UUID userId, String codeHash);

	Optional<CashOutCode> findByIdAndUserId(UUID id, UUID userId);

	/** Finds the code that {@link #use} would accept. There is never more than one. */
	Optional<CashOutCode> findFirstByUserIdAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(UUID userId,
			Instant now);

	/** Checks and changes the row in one statement, so only one of several requests gets 1 as the answer. */
	@Modifying
	@Query("update CashOutCode c set c.usedAt = :now where c.id = :id and c.usedAt is null and c.expiresAt > :now")
	int use(UUID id, Instant now);

	@Modifying
	@Query("""
			update CashOutCode c set c.expiresAt = :now
			where c.userId = :userId and c.usedAt is null and c.expiresAt > :now
			""")
	void expireAllOf(UUID userId, Instant now);

	@Modifying
	@Query("delete from CashOutCode c where c.expiresAt < :time")
	int deleteExpiredBefore(Instant time);

}
