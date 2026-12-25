package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.ledger.LedgerCheck.Mismatch;
import com.example.wallet.money.Money;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class LedgerCheckTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	LedgerCheck check;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MeterRegistry metrics;

	@Autowired
	TransactionTemplate tx;

	@Test
	void findsNothingAfterNormalPayments() {
		UUID ana = this.wallet.openAccountWith("Check Ana", "100.00");
		this.wallet.transfer(newKey(), ana, this.wallet.openAccount("Check Ben"), "25.00");

		assertThat(this.check.run()).isEmpty();
		assertThat(mismatchMetric()).isZero();
	}

	@Test
	void findsABalanceThatWasChangedWithoutAnEntry() {
		UUID ana = this.wallet.openAccountWith("Check Ana", "100.00");
		setBalance(ana, 10_001);
		try {
			assertThat(this.check.run()).containsExactly(new Mismatch(ana, new Money(10_001), new Money(10_000)));
			assertThat(mismatchMetric()).isOne();
		}
		finally {
			setBalance(ana, 10_000);
		}
	}

	/** The number of an earlier check would look as if the balances were still fine. */
	@Test
	void aCheckThatFailsLeavesTheResultUnknown() {
		assertThat(this.check.run()).isEmpty();
		assertThat(mismatchMetric()).isZero();

		this.tx.executeWithoutResult((status) -> {
			status.setRollbackOnly();
			// The check can't find its tables, but only in this transaction.
			this.jdbc.sql("SET LOCAL search_path TO pg_catalog").update();
			assertThatExceptionOfType(DataAccessException.class).isThrownBy(this.check::run);
		});

		assertThat(mismatchMetric()).isNaN();
	}

	private void setBalance(UUID accountId, long centavos) {
		this.jdbc.sql("UPDATE accounts SET balance = ? WHERE id = ?").param(centavos).param(accountId).update();
	}

	private double mismatchMetric() {
		return this.metrics.get("wallet.ledger.mismatches").gauge().value();
	}

}
