package com.example.wallet.user;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface LoginAttemptRepository extends JpaRepository<LoginAttempt, UUID> {

	List<LoginAttempt> findByUserIdAndSuccessfulOrderByAttemptedAtDesc(UUID userId, boolean successful, Limit limit);

	@Modifying
	@Query("delete from LoginAttempt a where a.attemptedAt < :time")
	int deleteOlderThan(Instant time);

}
