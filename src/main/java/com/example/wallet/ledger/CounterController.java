package com.example.wallet.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

	CounterController(LedgerEntryRepository entries) {
		this.entries = entries;
	}

	@GetMapping("/entries")
	List<CounterEntryResponse> latest(@CurrentUserId UUID agentId) {
		return this.entries.findLatestAtCounter(agentId, LATEST).stream().map(CounterEntryResponse::from).toList();
	}

	/** @param customer masked name */
	record CounterEntryResponse(UUID transactionId, TransactionType type, String customer, Money amount,
			Instant createdAt, boolean reversed) {

		static CounterEntryResponse from(CounterEntry entry) {
			return new CounterEntryResponse(entry.getTransactionId(), entry.getType(),
					entry.getCustomer().maskedName(), new Money(entry.getAmount()), entry.getCreatedAt(),
					entry.getReversalId() != null);
		}

	}

}
