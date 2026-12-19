package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The default limit is 50,000 pesos a day. */
@IntegrationTest
class DailyLimitTest {

	@Autowired
	WalletApi wallet;

	@Test
	void refusesATransferAboveTheDailyLimit() {
		UUID sender = this.wallet.openAccountWith("Limit Sender", "60000.00");
		UUID friend = this.wallet.openAccount("Limit Friend");
		this.wallet.transfer(newKey(), sender, friend, "30000.00");

		MvcTestResult tooMuch = this.wallet.transfer(newKey(), sender, friend, "20000.01");

		assertThat(tooMuch).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(read(tooMuch, "$.title")).isEqualTo("Daily limit reached");
		assertThat(read(tooMuch, "$.detail")).contains("20000.00");
		assertThat(this.wallet.balanceOf(sender)).isEqualTo("30000.00");
		assertThat(this.wallet.transfer(newKey(), sender, friend, "20000.00")).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void aSecondAccountDoesNotRaiseTheLimit() {
		UUID first = this.wallet.openAccountWith("Limit Splitter", "40000.00");
		UUID second = this.wallet.openAccountWith("Limit Splitter", "40000.00");
		UUID friend = this.wallet.openAccount("Limit Friend");
		this.wallet.transfer(newKey(), first, friend, "40000.00");

		assertThat(this.wallet.transfer(newKey(), second, friend, "10000.01"))
			.hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(this.wallet.transfer(newKey(), second, friend, "10000.00")).hasStatus(HttpStatus.CREATED);
	}

}
