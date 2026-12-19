package com.example.wallet.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

@IntegrationTest
class AccountApiTest {

	@Autowired
	WalletApi wallet;

	@Test
	void opensAnAccountWithZeroBalance() {
		UUID account = this.wallet.openAccount("Ana");

		assertThat(this.wallet.balanceOf(account)).isEqualTo("0.00");
	}

	@Test
	void listsOnlyTheAccountsOfTheCaller() {
		UUID first = this.wallet.openAccount("Carla");
		UUID second = this.wallet.openAccount("Carla");
		this.wallet.openAccount("Ana");

		assertThat(this.wallet.getAs("Carla", "/api/accounts")).hasStatusOk()
			.bodyJson()
			.extractingPath("$[*].id")
			.asArray()
			.containsExactly(first.toString(), second.toString());
	}

	@Test
	void returnsNotFoundForAnUnknownAccount() {
		assertThat(this.wallet.getAs("Ana", "/api/accounts/" + UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void hidesAccountsOfOtherUsers() {
		UUID ana = this.wallet.openAccount("Ana");

		assertThat(this.wallet.getAs("Ben", "/api/accounts/" + ana)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(this.wallet.getAs("Ben", "/api/accounts/" + ana + "/entries")).hasStatus(HttpStatus.NOT_FOUND);
	}

}
