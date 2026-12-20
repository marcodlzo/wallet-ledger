package com.example.wallet.ledger;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

/**
 * The other side of everything that happens at a counter. A payment locks its accounts until
 * it commits, so with only one of these, all cash-ins would queue for it. The balance of one
 * of them means nothing. Together they show how much money customers have.
 */
final class CashAccounts {

	/** Created by the migrations: the first one by version 1, the others by version 14. */
	static final List<UUID> ALL = IntStream.rangeClosed(1, 8).mapToObj((i) -> new UUID(0, i)).toList();

	private CashAccounts() {
	}

	static UUID pickOne() {
		return ALL.get(ThreadLocalRandom.current().nextInt(ALL.size()));
	}

}
