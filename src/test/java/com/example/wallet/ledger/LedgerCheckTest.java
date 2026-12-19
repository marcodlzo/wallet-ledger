package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.ledger.LedgerCheck.Mismatch;
import com.example.wallet.money.Money;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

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

	private void setBalance(UUID accountId, long centavos) {
		this.jdbc.sql("UPDATE accounts SET balance = ? WHERE id = ?").param(centavos).param(accountId).update();
	}

	private double mismatchMetric() {
		return this.metrics.get("wallet.ledger.mismatches").gauge().value();
	}

}
