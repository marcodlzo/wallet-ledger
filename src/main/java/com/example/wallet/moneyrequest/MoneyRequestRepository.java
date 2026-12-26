package com.example.wallet.moneyrequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.wallet.user.User;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface MoneyRequestRepository extends JpaRepository<MoneyRequest, UUID> {

	Optional<MoneyRequest> findByRequesterIdAndIdempotencyKey(UUID requesterId, String idempotencyKey);

	/** Empty for a request that was withheld, because this user does not know about it. */
	@Query("select r from MoneyRequest r where r.id = :id and r.payerId = :payerId and not r.withheld")
	Optional<MoneyRequest> findReceived(UUID id, UUID payerId);

	Optional<MoneyRequest> findByIdAndRequesterId(UUID id, UUID requesterId);

	/** Checks and changes the row in one statement, so only one of several requests gets 1 as the answer. */
	@Modifying
	@Query("""
			update MoneyRequest r set r.status = :outcome, r.closedAt = :now
			where r.id = :id and r.status = OPEN and r.expiresAt > :now
			""")
	int close(UUID id, MoneyRequest.Status outcome, Instant now);

	/** Leaves out what was withheld: the person who asked would wonder who declined it. */
	@Modifying
	@Query("""
			update MoneyRequest r set r.status = DECLINED, r.closedAt = :now
			where r.payerId = :payerId and r.requesterId = :requesterId and r.status = OPEN and r.expiresAt > :now
			and not r.withheld
			""")
	void declineAllOpen(UUID payerId, UUID requesterId, Instant now);

	/** Reads the row again, even if this request was loaded before. */
	@Query("select r.status from MoneyRequest r where r.id = :id")
	MoneyRequest.Status findStatus(UUID id);

	/** What this user can still pay, with the person who asks for it. */
	@Query("""
			select r, u from MoneyRequest r join User u on u.id = r.requesterId
			where r.payerId = :userId and r.status = OPEN and r.expiresAt > :now and not r.withheld
			order by r.createdAt desc
			""")
	List<RequestAndPerson> findOpenTo(UUID userId, Instant now, Limit limit);

	/** What this user asked for and is open or ended after a moment, with the person who should pay. */
	@Query("""
			select r, u from MoneyRequest r join User u on u.id = r.payerId
			where r.requesterId = :userId and r.status <> CANCELLED and coalesce(r.closedAt, r.expiresAt) > :endedAfter
			order by r.createdAt desc
			""")
	List<RequestAndPerson> findLatestBy(UUID userId, Instant endedAfter, Limit limit);

	record RequestAndPerson(MoneyRequest request, User person) {
	}

}
