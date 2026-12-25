package com.example.wallet.ledger;

import java.util.List;
import java.util.UUID;

import com.example.wallet.money.Money;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Compares every stored balance with the sum of its entries. The application never lets
 * them differ, so a mismatch means a bug or a manual change. It only reports: a person has
 * to find out which of the two is right.
 */
@Component
class LedgerCheck {

	private static final Log logger = LogFactory.getLog(LedgerCheck.class);

	private final JdbcClient jdbc;

	/** Null until the first check, and after one that failed. */
	private volatile Integer mismatches;

	LedgerCheck(JdbcClient jdbc, MeterRegistry metrics) {
		this.jdbc = jdbc;
		// A gauge without a number shows as "not a number", so nobody can mistake "unknown" for "fine".
		Gauge.builder("wallet.ledger.mismatches", () -> this.mismatches)
			.description("Accounts whose balance differed from their entries in the last check")
			.register(metrics);
	}

	/** One statement sees one moment in time, so payments can continue meanwhile. */
	@Scheduled(cron = "0 30 2 * * *", zone = "Asia/Manila")
	List<Mismatch> run() {
		List<Mismatch> found;
		try {
			found = findMismatches();
		}
		catch (RuntimeException ex) {
			// The number of an earlier check says nothing about today.
			this.mismatches = null;
			throw ex;
		}
		this.mismatches = found.size();
		if (found.isEmpty()) {
			logger.info("Every balance matches its ledger entries");
		}
		else {
			logger.error("Balances that do not match their ledger entries: " + found);
		}
		return found;
	}

	private List<Mismatch> findMismatches() {
		return this.jdbc.sql("""
				SELECT a.id, a.balance, coalesce(sum(e.amount), 0)::bigint AS sum_of_entries
				FROM accounts a LEFT JOIN ledger_entries e ON e.account_id = a.id
				GROUP BY a.id
				HAVING a.balance <> coalesce(sum(e.amount), 0)
				ORDER BY a.id
				""")
			.query((row, i) -> new Mismatch(row.getObject("id", UUID.class), new Money(row.getLong("balance")),
					new Money(row.getLong("sum_of_entries"))))
			.list();
	}

	record Mismatch(UUID accountId, Money balance, Money sumOfEntries) {
	}

}
