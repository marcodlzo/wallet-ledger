package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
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

	@Autowired
	DailyLimit dailyLimit;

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

	@Test
	void showsHowMuchTheUserCanStillSendToday() {
		UUID sender = this.wallet.openAccountWith("Limit Reader", "1000.00");
		UUID friend = this.wallet.openAccount("Limit Friend");
		this.wallet.transfer(newKey(), sender, friend, "250.50");

		MvcTestResult limit = this.wallet.getAs("Limit Reader", "/api/transfer-limit");

		assertThat(limit).hasStatusOk();
		assertThat(read(limit, "$.daily")).isEqualTo("50000.00");
		assertThat(read(limit, "$.remaining")).isEqualTo("49749.50");
	}

	@Test
	void onlySuccessfulTransfersCountAndEachCountsOnce() {
		UUID sender = this.wallet.openAccountWith("Limit Retrier", "100.00");
		UUID friend = this.wallet.openAccountWith("Limit Payer", "100.00");
		String key = newKey();
		this.wallet.transfer(key, sender, friend, "40.00");
		this.wallet.transfer(key, sender, friend, "40.00");
		this.wallet.transfer(newKey(), sender, friend, "5000.00");
		this.wallet.transfer(newKey(), friend, sender, "10.00");

		assertThat(read(this.wallet.getAs("Limit Retrier", "/api/transfer-limit"), "$.remaining"))
			.isEqualTo("49960.00");
	}

	@Test
	void aNewDayStartsAtMidnightInManila() {
		UUID sender = this.wallet.openAccountWith("Limit Night Owl", "100.00");
		MvcTestResult receipt = this.wallet.transfer(newKey(), sender, this.wallet.openAccount("Limit Friend"), "60.00");
		UUID userId = this.wallet.userId("Limit Night Owl");
		Instant midnight = Instant.parse(read(receipt, "$.createdAt"))
			.atZone(ZoneId.of("Asia/Manila"))
			.toLocalDate()
			.plusDays(1)
			.atStartOfDay(ZoneId.of("Asia/Manila"))
			.toInstant();

		assertThat(this.dailyLimit.statusOf(userId, midnight.minusSeconds(1)).remaining()).hasToString("49940.00");
		assertThat(this.dailyLimit.statusOf(userId, midnight).remaining()).hasToString("50000.00");
	}

	/** A payment from just before midnight can wait for a lock until others from after midnight are done. */
	@Test
	void whatWasSentTheNextDayDoesNotCount() {
		UUID sender = this.wallet.openAccountWith("Limit Early Bird", "100.00");
		MvcTestResult receipt = this.wallet.transfer(newKey(), sender, this.wallet.openAccount("Limit Friend"), "60.00");
		UUID userId = this.wallet.userId("Limit Early Bird");
		Instant midnight = Instant.parse(read(receipt, "$.createdAt"))
			.atZone(ZoneId.of("Asia/Manila"))
			.toLocalDate()
			.atStartOfDay(ZoneId.of("Asia/Manila"))
			.toInstant();

		assertThat(this.dailyLimit.statusOf(userId, midnight.minusSeconds(1)).remaining()).hasToString("50000.00");
		assertThat(this.dailyLimit.statusOf(userId, midnight).remaining()).hasToString("49940.00");
	}

}
