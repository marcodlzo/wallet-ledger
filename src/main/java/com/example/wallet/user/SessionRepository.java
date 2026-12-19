package com.example.wallet.user;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface SessionRepository extends JpaRepository<Session, UUID> {

	List<Session> findByUserIdAndExpiresAtAfterOrderByCreatedAtDesc(UUID userId, Instant now);

	@Modifying
	@Query("delete from Session s where s.id = :id and s.userId = :userId")
	void deleteOwnedBy(UUID userId, UUID id);

	@Modifying
	@Query("delete from Session s where s.userId = :userId and s.id <> :keptId")
	void deleteOthers(UUID userId, UUID keptId);

	@Modifying
	@Query("delete from Session s where s.expiresAt < :time")
	int deleteExpiredBefore(Instant time);

}
