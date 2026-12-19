package com.example.wallet;

import java.io.UnsupportedEncodingException;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Small HTTP client for the wallet API, so tests read as a sequence of user actions. */
public final class WalletApi {

	private final MockMvcTester mvc;

	public WalletApi(MockMvcTester mvc) {
		this.mvc = mvc;
	}

	public static String newKey() {
		return UUID.randomUUID().toString();
	}

	public UUID openAccount(String ownerName) {
		MvcTestResult result = this.mvc.post()
			.uri("/api/accounts")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"ownerName\":\"%s\"}".formatted(ownerName))
			.exchange();
		return UUID.fromString(read(result, "$.id"));
	}

	public UUID openAccountWith(String ownerName, String amount) {
		UUID accountId = openAccount(ownerName);
		cashIn(newKey(), accountId, amount);
		return accountId;
	}

	public MvcTestResult cashIn(String idempotencyKey, UUID accountId, String amount) {
		return this.mvc.post()
			.uri("/api/cash-ins")
			.header("Idempotency-Key", idempotencyKey)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"accountId\":\"%s\",\"amount\":\"%s\"}".formatted(accountId, amount))
			.exchange();
	}

	public MvcTestResult transfer(String idempotencyKey, UUID from, UUID to, String amount) {
		return this.mvc.post()
			.uri("/api/transfers")
			.header("Idempotency-Key", idempotencyKey)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":\"%s\"}".formatted(from, to, amount))
			.exchange();
	}

	public MvcTestResult entries(UUID accountId) {
		return this.mvc.get().uri("/api/accounts/{id}/entries", accountId).exchange();
	}

	public String balanceOf(UUID accountId) {
		return read(this.mvc.get().uri("/api/accounts/{id}", accountId).exchange(), "$.balance");
	}

	public static String read(MvcTestResult result, String path) {
		try {
			return JsonPath.read(result.getResponse().getContentAsString(), path);
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
