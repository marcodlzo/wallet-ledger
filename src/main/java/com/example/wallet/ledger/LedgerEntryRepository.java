package com.example.wallet.ledger;

import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

	@Query("select e from LedgerEntry e join fetch e.transaction where e.accountId = :accountId order by e.id desc")
	Slice<LedgerEntry> findNewestFirst(UUID accountId, Pageable page);

}
