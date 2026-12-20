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

	/**
	 * Empty if the password is no longer the one that was checked. PostgreSQL compares it again
	 * after it waited for the lock, so a change that was being saved counts too.
	 */
	@Query(nativeQuery = true, value = """
			SELECT 1 FROM users WHERE id = :userId AND password_hash = :checkedHash FOR NO KEY UPDATE
			""")
	Optional<Integer> lockIfPasswordIsStill(UUID userId, String checkedHash);

}
