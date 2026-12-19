package com.example.wallet.account;

import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newMobileNumber;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class RecipientApiTest {

	@Autowired
	WalletApi wallet;

	@Test
	void findsTheFirstAccountOfAMobileNumberAndMasksTheName() {
		UUID first = this.wallet.openAccount("Rosa Lim");
		this.wallet.openAccount("Rosa Lim");

		MvcTestResult lookup = this.wallet.lookUpRecipientAs("Ana", this.wallet.mobileNumberOf("Rosa Lim"));

		assertThat(lookup).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				{"accountId": "%s", "name": "Ro••• L."}
				""".formatted(first));
	}

	@Test
	void doesNotRevealThatANumberIsRegisteredWithoutAnAccount() {
		MvcTestResult noAccount = this.wallet.lookUpRecipientAs("Ana", this.wallet.mobileNumberOf("Nobody Yet"));
		MvcTestResult notRegistered = this.wallet.lookUpRecipientAs("Ana", newMobileNumber());

		assertThat(noAccount).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(notRegistered).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(body(noAccount)).contains("Recipient not found").isEqualTo(body(notRegistered));
	}

	@Test
	void rejectsANumberThatIsNotAPhilippineMobileNumber() {
		assertThat(this.wallet.lookUpRecipientAs("Ana", "09171234567")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void limitsHowManyNumbersOnePersonCanTry() {
		for (int i = 0; i < 30; i++) {
			assertThat(this.wallet.lookUpRecipientAs("Collector", newMobileNumber())).hasStatus(HttpStatus.NOT_FOUND);
		}

		assertThat(this.wallet.lookUpRecipientAs("Collector", newMobileNumber()))
			.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void requiresLogin() {
		assertThat(this.wallet.lookUpRecipientWithToken(null, newMobileNumber())).hasStatus(HttpStatus.UNAUTHORIZED);
	}

}
