package com.example.wallet.account;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, UUID> {

	Optional<Account> findByIdAndOwnerId(UUID id, UUID ownerId);

	List<Account> findByOwnerIdOrderByCreatedAt(UUID ownerId);

	Optional<Account> findFirstByOwnerIdOrderByCreatedAt(UUID ownerId);

	long countByOwnerId(UUID ownerId);

	boolean existsByOwnerId(UUID ownerId);

	/**
	 * Locks the rows until the transaction ends. The fixed order matters: two transfers
	 * between the same accounts always lock them in the same sequence, so they queue
	 * instead of deadlocking.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from Account a where a.id in :ids order by a.id")
	List<Account> findAllForUpdate(Collection<UUID> ids);

}
