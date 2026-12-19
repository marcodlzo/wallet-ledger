package com.example.wallet.user;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface SessionRepository extends JpaRepository<Session, UUID> {

	@Modifying
	@Query("delete from Session s where s.id = :id and s.userId = :userId")
	void deleteOwnedBy(UUID userId, UUID id);

}
