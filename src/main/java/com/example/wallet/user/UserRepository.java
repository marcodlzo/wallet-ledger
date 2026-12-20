package com.example.wallet.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface UserRepository extends JpaRepository<User, UUID> {

	Optional<User> findByMobileNumber(String mobileNumber);

	/**
	 * Not a plain FOR UPDATE: every insert of a row that points to this user shares a lock on it
	 * through the foreign key, so two transfers would each wait for the other to let go.
	 */
	@Query(nativeQuery = true, value = "SELECT 1 FROM users WHERE id = :userId FOR NO KEY UPDATE")
	int lock(UUID userId);

}
