package com.example.wallet.ledger;

import java.util.EnumMap;
import java.util.Map;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Counts what the ledger did since the application started. The ledger itself stays the only proof. */
@Component
class LedgerMetrics {

	private final Map<TransactionType, Counter> posted = new EnumMap<>(TransactionType.class);

	/** Registers every type at once, so a type that did not happen yet shows as zero, not as missing. */
	LedgerMetrics(MeterRegistry metrics) {
		for (TransactionType type : TransactionType.values()) {
			this.posted.put(type, Counter.builder("wallet.ledger.transactions")
				.description("Transactions that were committed to the ledger")
				.tag("type", type.name())
				.register(metrics));
		}
	}

	/** Runs after the commit, because PostgreSQL can still refuse a transaction at that moment. */
	@TransactionalEventListener
	void count(Receipt receipt) {
		this.posted.get(receipt.type()).increment();
	}

}
