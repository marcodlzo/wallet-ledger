package com.example.wallet.ledger;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.wallet.user.User;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

	@Query("""
			select e from LedgerEntry e join fetch e.transaction
			where e.accountId = :accountId and e.id < :beforeId and e.amount between :least and :most
			order by e.id desc
			""")
	Slice<LedgerEntry> findNewestFirst(UUID accountId, long beforeId, long least, long most, Pageable page);

	@Query("select e.id from LedgerEntry e where e.accountId = :accountId and e.transaction.id = :transactionId")
	Optional<Long> findId(UUID accountId, UUID transactionId);

	/** The people on the other side of these transactions. A cash-in has none. */
	@Query("""
			select e.transaction.id as transactionId, u as person
			from LedgerEntry e join Account a on a.id = e.accountId join User u on u.id = a.ownerId
			where e.transaction.id in :transactionIds and e.accountId <> :accountId
			""")
	List<Counterparty> findCounterparties(UUID accountId, Collection<UUID> transactionIds);

	/** The first and last entry of one account from start until just before end. An empty range if there are none. */
	@Query("""
			select coalesce(min(e.id), 1) as firstId, coalesce(max(e.id), 0) as lastId
			from LedgerEntry e join e.transaction t
			where e.accountId = :accountId and t.createdAt >= :start and t.createdAt < :end
			""")
	EntryRange findRange(UUID accountId, Instant start, Instant end);

	/**
	 * The next 1000 entries of one account in this range. The person is null for a cash-in. The entries are
	 * picked before the joins. Otherwise PostgreSQL may join the whole rest of a long range for each part.
	 */
	@Query("""
			select e.id as entryId, t.id as transactionId, t.type as type, t.createdAt as createdAt, t.note as note,
			       e.amount as amount, e.balanceAfter as balanceAfter, u as person
			from (select p.id as id from LedgerEntry p
			      where p.accountId = :accountId and p.id between :firstId and :lastId
			      order by p.id
			      limit 1000) part
			join LedgerEntry e on e.id = part.id join e.transaction t
			join LedgerEntry other on other.transaction = t and other.accountId <> e.accountId
			join Account a on a.id = other.accountId left join User u on u.id = a.ownerId
			order by e.id
			""")
	List<StatementLine> findOldestFirst(UUID accountId, long firstId, long lastId);

	/**
	 * The people this user sent money to, starting with the last one. Only the last 200 transfers count, because
	 * reading a long history would make the user wait. Not those who were only paid because they asked for it: the
	 * user never saw their number. Older rows don't say so, but the fingerprint of such a payment ends with the id
	 * of the request. An old note that ends like an id is left out too.
	 */
	@Query("""
			select u
			from (select a.ownerId as personId, t.createdAt as paidAt
			      from LedgerEntry e join e.transaction t join Account a on a.id = e.accountId
			      where t.requestedBy = :userId and t.type = TRANSFER and a.ownerId <> :userId
			            and (t.paysRequest = false or (t.paysRequest is null
			                 and t.requestFingerprint not like '%:________-____-____-____-____________'))
			      order by t.createdAt desc
			      limit 200) latest
			join User u on u.id = latest.personId
			group by u
			order by max(latest.paidAt) desc
			""")
	List<User> findRecentRecipients(UUID userId, Limit limit);

	@Query("select e.accountId from LedgerEntry e where e.transaction.id = :transactionId and e.amount > 0")
	UUID findReceivingAccount(UUID transactionId);

	@Query("select e.accountId from LedgerEntry e where e.transaction.id = :transactionId and e.amount < 0")
	UUID findPayingAccount(UUID transactionId);

	/**
	 * The entries of the customers, not those of the clearing accounts on the other side. Continues after
	 * the transaction with this time and id. Only the id tells transactions of the same time apart.
	 */
	@Query("""
			select t.id as transactionId, t.type as type, t.amount as amount, t.createdAt as createdAt,
			       u as customer, reversal.id as reversalId
			from LedgerEntry e join e.transaction t join Account a on a.id = e.accountId join User u on u.id = a.ownerId
			left join LedgerTransaction reversal on reversal.reverses = t.id
			where t.requestedBy = :agentId and t.type in (CASH_IN, CASH_OUT)
			      and t.createdAt <= :time and (t.createdAt < :time or t.id > :id)
			order by t.createdAt desc, t.id
			""")
	Slice<CounterEntry> findNewestAtCounter(UUID agentId, Instant time, UUID id, Pageable page);

	interface CounterEntry {

		UUID getTransactionId();

		TransactionType getType();

		long getAmount();

		Instant getCreatedAt();

		User getCustomer();

		UUID getReversalId();

	}

	interface EntryRange {

		long getFirstId();

		long getLastId();

	}

	interface StatementLine {

		long getEntryId();

		UUID getTransactionId();

		TransactionType getType();

		Instant getCreatedAt();

		String getNote();

		long getAmount();

		long getBalanceAfter();

		User getPerson();

	}

	interface Counterparty {

		UUID getTransactionId();

		User getPerson();

	}

}
