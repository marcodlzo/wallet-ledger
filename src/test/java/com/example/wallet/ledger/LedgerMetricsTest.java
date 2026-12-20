package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.example.wallet.money.Money;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class LedgerMetricsTest {

	private static final Money TEN_PESOS = new Money(1_000);

	@Autowired
	WalletApi wallet;

	@Autowired
	LedgerService ledger;

	@Autowired
	MeterRegistry metrics;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void countsEachTypeOfTransaction() {
		UUID ana = this.wallet.openAccount("Metric Ana");
		UUID ben = this.wallet.openAccount("Metric Ben");
		double cashIns = posted("CASH_IN");
		double transfers = posted("TRANSFER");
		double cashOuts = posted("CASH_OUT");
		double reversals = posted("REVERSAL");

		this.wallet.cashIn(newKey(), ana, "100.00");
		String wrong = read(this.wallet.cashIn(newKey(), ana, "50.00"), "$.transactionId");
		this.wallet.reverseCashIn(newKey(), UUID.fromString(wrong));
		this.wallet.transfer(newKey(), ana, ben, "10.00");
		this.wallet.cashOut(newKey(), "Metric Ana", read(this.wallet.cashOutCodeAs("Metric Ana", ana, "5.00"), "$.code"));

		assertThat(posted("CASH_IN") - cashIns).isEqualTo(2);
		assertThat(posted("TRANSFER") - transfers).isEqualTo(1);
		assertThat(posted("CASH_OUT") - cashOuts).isEqualTo(1);
		assertThat(posted("REVERSAL") - reversals).isEqualTo(1);
	}

	@Test
	void doesNotCountARetry() {
		UUID ana = this.wallet.openAccount("Metric Ana");
		String key = newKey();
		this.wallet.cashIn(key, ana, "100.00");
		double before = posted("CASH_IN");

		assertThat(this.wallet.cashIn(key, ana, "100.00")).hasStatus(HttpStatus.CREATED);

		assertThat(posted("CASH_IN")).isEqualTo(before);
	}

	@Test
	void countsOnlyAfterTheCommit() {
		UUID ana = this.wallet.openAccount("Metric Ana");
		UUID agent = this.wallet.agentId();
		double before = posted("CASH_IN");

		this.tx.executeWithoutResult((status) -> {
			this.ledger.cashIn(agent, newKey(), ana, TEN_PESOS);
			assertThat(posted("CASH_IN")).isEqualTo(before);
		});

		assertThat(posted("CASH_IN") - before).isEqualTo(1);
	}

	/** PostgreSQL checks at the commit that entries sum to zero, so even the last step can fail. */
	@Test
	void doesNotCountATransactionWhoseCommitFails() {
		UUID ana = this.wallet.openAccount("Metric Ana");
		UUID agent = this.wallet.agentId();
		double before = posted("CASH_IN");

		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
			Receipt receipt = this.ledger.cashIn(agent, newKey(), ana, TEN_PESOS);
			this.jdbc.sql("""
					INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
					VALUES (?, ?, 500, 1500)""").param(receipt.transactionId()).param(ana).update();
		})).hasStackTraceContaining("does not balance");

		assertThat(posted("CASH_IN")).isEqualTo(before);
	}

	private double posted(String type) {
		return this.metrics.get("wallet.ledger.transactions").tag("type", type).counter().count();
	}

}
