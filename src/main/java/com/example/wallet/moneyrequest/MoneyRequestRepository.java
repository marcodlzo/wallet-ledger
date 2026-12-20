package com.example.wallet.moneyrequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.wallet.user.User;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface MoneyRequestRepository extends JpaRepository<MoneyRequest, UUID> {

	Optional<MoneyRequest> findByRequesterIdAndIdempotencyKey(UUID requesterId, String idempotencyKey);

	/** What this user can still pay, with the person who asks for it. */
	@Query("""
			select r, u from MoneyRequest r join User u on u.id = r.requesterId
			where r.payerId = :userId and r.status = OPEN and r.expiresAt > :now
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
