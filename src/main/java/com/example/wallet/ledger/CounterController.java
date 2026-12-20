package com.example.wallet.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.wallet.ledger.CashDrawer.Totals;
import com.example.wallet.ledger.LedgerEntryRepository.CounterEntry;
import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import org.springframework.data.domain.Limit;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows agents their own work. Only for agents: see SecurityConfiguration. */
@RestController
@RequestMapping("/api/counter")
class CounterController {

	private static final Limit LATEST = Limit.of(50);

	private final LedgerEntryRepository entries;

	private final CashDrawer drawer;

	CounterController(LedgerEntryRepository entries, CashDrawer drawer) {
		this.entries = entries;
		this.drawer = drawer;
	}

	@GetMapping("/entries")
	List<CounterEntryResponse> latest(@CurrentUserId UUID agentId) {
		Instant now = Instant.now();
		return this.entries.findLatestAtCounter(agentId, LATEST)
			.stream()
			.map((entry) -> CounterEntryResponse.from(entry, now))
			.toList();
	}

	@GetMapping("/today")
	Totals today(@CurrentUserId UUID agentId) {
		return this.drawer.totalsOn(agentId, Instant.now());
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
