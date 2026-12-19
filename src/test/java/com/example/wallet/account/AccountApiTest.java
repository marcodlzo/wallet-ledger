package com.example.wallet.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.wallet.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@IntegrationTest
class AccountApiTest {

	@Autowired
	MockMvcTester mvc;

	@Test
	void opensAnAccountWithZeroBalance() {
		assertThat(mvc.post()
			.uri("/api/accounts")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"ownerName\":\"Ana Reyes\"}"))
			.hasStatus(HttpStatus.CREATED)
			.bodyJson()
			.extractingPath("$.balance")
			.isEqualTo("0.00");
	}

	@Test
	void rejectsABlankOwnerName() {
		assertThat(mvc.post()
			.uri("/api/accounts")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"ownerName\":\"  \"}"))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void returnsNotFoundForAnUnknownAccount() {
		assertThat(mvc.get().uri("/api/accounts/{id}", UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
	}

}
