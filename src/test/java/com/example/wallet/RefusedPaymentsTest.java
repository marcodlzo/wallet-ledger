package com.example.wallet;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

@IntegrationTest
class RefusedPaymentsTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	MeterRegistry metrics;

	@Test
	void countsRefusedPaymentsByReason() {
		UUID ana = this.wallet.openAccountWith("Refused Ana", "60000.00");
		UUID ben = this.wallet.openAccount("Refused Ben");
		double noFunds = refused("InsufficientFunds");
		double overLimit = refused("DailyLimitExceeded");

		assertThat(this.wallet.transfer(newKey(), ben, ana, "1.00")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.transfer(newKey(), ana, ben, "50000.01")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

		assertThat(refused("InsufficientFunds") - noFunds).isEqualTo(1);
		assertThat(refused("DailyLimitExceeded") - overLimit).isEqualTo(1);
	}

	/** This one never reaches the ledger. */
	@Test
	void countsAWrongCashOutCode() {
		UUID ana = this.wallet.openAccountWith("Refused Code", "100.00");
		String code = read(this.wallet.cashOutCodeAs("Refused Code", ana, "10.00"), "$.code");
		double before = refused("CodeNotAccepted");

		this.wallet.cashOut(newKey(), "Refused Code", code.startsWith("1") ? "200000" : "100000");

		assertThat(refused("CodeNotAccepted") - before).isEqualTo(1);
	}

	@Test
	void countsARefusedPaymentOfARequest() {
		UUID ana = this.wallet.openAccount("Refused Asker");
		UUID ben = this.wallet.openAccount("Refused Asked");
		String request = read(this.wallet.askForMoney(newKey(), ana, "Refused Asked", "1.00", ""), "$.id");
		double before = refused("InsufficientFunds");

		this.wallet.payRequest(newKey(), request, ben);

		assertThat(refused("InsufficientFunds") - before).isEqualTo(1);
	}

	/** Asking has an idempotency key too, but moves no money. */
	@Test
	void aRefusedRequestForMoneyIsNotAPayment() {
		UUID ana = this.wallet.openAccount("Refused Selfish");
		double before = refused("SelfRequest");

		assertThat(this.wallet.askForMoney(newKey(), ana, "Refused Selfish", "1.00", ""))
			.hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(refused("SelfRequest")).isEqualTo(before);
	}

	@Test
	void aRefusedPaymentIsNotCountedAsPosted() {
		UUID ana = this.wallet.openAccount("Refused Empty");
		UUID ben = this.wallet.openAccount("Refused Ben");
		double before = posted();

		this.wallet.transfer(newKey(), ana, ben, "1.00");

		assertThat(posted()).isEqualTo(before);
	}

	@Test
	void aRetryOfASuccessfulPaymentIsNotARefusal() {
		UUID ana = this.wallet.openAccountWith("Refused Retry", "1.00");
		UUID ben = this.wallet.openAccount("Refused Ben");
		String key = newKey();
		this.wallet.transfer(key, ana, ben, "1.00");
		double before = allRefused();

		// The account is empty now, so this would be refused if it were a new payment.
		assertThat(this.wallet.transfer(key, ana, ben, "1.00")).hasStatus(HttpStatus.CREATED);

		assertThat(allRefused()).isEqualTo(before);
	}

	@Test
	void errorsThatAreNotAboutAPaymentAreNotCounted() {
		UUID ana = this.wallet.openAccount("Refused Ana");
		double before = allRefused();

		assertThat(this.wallet.getAs("Refused Ana", "/api/accounts/" + UUID.randomUUID()))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.transfer(newKey(), ana, ana, "not a number")).hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(allRefused()).isEqualTo(before);
	}

	private double refused(String reason) {
		return sum(this.metrics.find("wallet.payments.refused").tag("reason", reason).counters());
	}

	private double allRefused() {
		return sum(this.metrics.find("wallet.payments.refused").counters());
	}

	private double posted() {
		return sum(this.metrics.find("wallet.ledger.transactions").counters());
	}

	private static double sum(Iterable<Counter> counters) {
		double sum = 0;
		for (Counter counter : counters) {
			sum += counter.count();
		}
		return sum;
	}

}
