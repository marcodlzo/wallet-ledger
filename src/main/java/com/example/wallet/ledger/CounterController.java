package com.example.wallet.ledger;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.example.wallet.ledger.CashDrawer.Totals;
import com.example.wallet.ledger.LedgerEntryRepository.CounterEntry;
import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Shows agents their own work. Only for agents: see SecurityConfiguration. */
@RestController
@RequestMapping("/api/counter")
class CounterController {

	private static final Pageable PAGE = PageRequest.ofSize(50);

	private static final Set<TransactionType> LISTED = Set.of(TransactionType.CASH_IN, TransactionType.CASH_OUT);

	/** Later than every entry, so the list starts at the newest. PostgreSQL can't store Instant.MAX. */
	private static final Instant END_OF_TIME = Instant.parse("9999-12-31T00:00:00Z");

	private final LedgerEntryRepository entries;

	private final LedgerTransactionRepository transactions;

	private final CashDrawer drawer;

	CounterController(LedgerEntryRepository entries, LedgerTransactionRepository transactions, CashDrawer drawer) {
		this.entries = entries;
		this.transactions = transactions;
		this.drawer = drawer;
	}

	/** To get the next page, the client passes the last transaction it has, like for the entries of an account. */
	@GetMapping("/entries")
	CounterPage entries(@CurrentUserId UUID agentId, @RequestParam(required = false) UUID before) {
		if (before == null) {
			return page(agentId, END_OF_TIME, new UUID(0, 0));
		}
		// The transaction of another agent looks missing, so nobody can find out when it was.
		return this.transactions.findByIdAndRequestedByAndTypeIn(before, agentId, LISTED)
			.map((last) -> page(agentId, last.getCreatedAt(), last.getId()))
			.orElseGet(() -> new CounterPage(List.of(), false));
	}

	private CounterPage page(UUID agentId, Instant time, UUID id) {
		Instant now = Instant.now();
		Slice<CounterEntry> slice = this.entries.findNewestAtCounter(agentId, time, id, PAGE);
		return new CounterPage(slice.map((entry) -> CounterEntryResponse.from(entry, now)).getContent(),
				slice.hasNext());
	}

	@GetMapping("/today")
	Totals today(@CurrentUserId UUID agentId) {
		return this.drawer.totalsOn(agentId, ManilaTime.of(Instant.now()).toLocalDate());
	}

	/** For an agent who counts the drawer later. A day without entries has zeros, also in the future. */
	@GetMapping("/days/{date}")
	Totals day(@CurrentUserId UUID agentId, @PathVariable @DateTimeFormat(iso = ISO.DATE) LocalDate date) {
		return this.drawer.totalsOn(agentId, date);
	}

	record CounterPage(List<CounterEntryResponse> items, boolean hasNext) {
	}

	/**
	 * @param customer masked name
	 * @param reversible whether it is a cash-in that can still be taken back, if the customer has the money
	 */
	record CounterEntryResponse(UUID transactionId, TransactionType type, String customer, Money amount,
			Instant createdAt, boolean reversed, boolean reversible) {

		static CounterEntryResponse from(CounterEntry entry, Instant now) {
			boolean reversed = entry.getReversalId() != null;
			boolean reversible = entry.getType() == TransactionType.CASH_IN && !reversed
					&& LedgerService.isInTimeToReverse(entry.getCreatedAt(), now);
			return new CounterEntryResponse(entry.getTransactionId(), entry.getType(),
					entry.getCustomer().maskedName(), new Money(entry.getAmount()), entry.getCreatedAt(),
					reversed, reversible);
		}

	}

}
