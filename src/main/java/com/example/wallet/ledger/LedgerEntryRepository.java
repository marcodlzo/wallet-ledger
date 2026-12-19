package com.example.wallet.ledger;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.example.wallet.user.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

	@Query("select e from LedgerEntry e join fetch e.transaction where e.accountId = :accountId order by e.id desc")
	Slice<LedgerEntry> findNewestFirst(UUID accountId, Pageable page);

	/** The people on the other side of these transactions. A cash-in has none. */
	@Query("""
			select e.transaction.id as transactionId, u as person
			from LedgerEntry e join Account a on a.id = e.accountId join User u on u.id = a.ownerId
			where e.transaction.id in :transactionIds and e.accountId <> :accountId
			""")
	List<Counterparty> findCounterparties(UUID accountId, Collection<UUID> transactionIds);

	interface Counterparty {

		UUID getTransactionId();

		User getPerson();

	}

}
