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

	/** Forgets the device of one login, unless the login to keep is on the same device. */
	@Modifying
	@Query("""
			delete from KnownDevice d
			where d.id = (select s.knownDeviceId from Session s where s.id = :sessionId and s.userId = :userId)
			      and d.id is distinct from (select s.knownDeviceId from Session s where s.id = :keptSessionId)
			""")
	void deleteOfSession(UUID userId, UUID sessionId, UUID keptSessionId);

	@Modifying
	@Query("""
			delete from KnownDevice d
			where d.userId = :userId
			      and d.id is distinct from (select s.knownDeviceId from Session s where s.id = :keptSessionId)
			""")
	void deleteOthers(UUID userId, UUID keptSessionId);

	@Modifying
	@Query("delete from KnownDevice d where d.lastUsedAt < :time")
	int deleteUnusedSince(Instant time);

}
