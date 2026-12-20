package com.example.wallet.user;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface KnownDeviceRepository extends JpaRepository<KnownDevice, UUID> {

	/** The same single query for every mobile number, so response time does not reveal which numbers exist. */
	@Query("""
			select d from KnownDevice d join User u on u.id = d.userId
			where u.mobileNumber = :mobileNumber and d.tokenHash in :tokenHashes
			order by d.lastUsedAt desc
			""")
	Optional<KnownDevice> findByMobileNumber(String mobileNumber, Collection<String> tokenHashes, Limit limit);

	@Modifying
	@Query("update KnownDevice d set d.lastUsedAt = :now where d.id = :id")
	int use(UUID id, Instant now);

}
