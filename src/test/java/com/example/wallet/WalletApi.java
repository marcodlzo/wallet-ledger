package com.example.wallet;

import java.io.UnsupportedEncodingException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Small HTTP client for the wallet API, so tests read as a sequence of user actions.
 * People are named, for example "Ana". Each is registered and logged in on first use.
 */
public final class WalletApi {

	public static final String AGENT_MOBILE_NUMBER = "+639000000001";

	public static final String AGENT_PASSWORD = "agent-test-password";

	public static final String PASSWORD = "correct-horse-battery";

	/** For the monitoring system, which is not a user. */
	public static final String METRICS_TOKEN = "metrics-token-for-tests-0123456789";

	private final MockMvcTester mvc;

	private final Map<String, Person> people = new ConcurrentHashMap<>();

	private final Map<UUID, String> accountOwners = new ConcurrentHashMap<>();

	private volatile String agentToken;

	WalletApi(MockMvcTester mvc) {
		this.mvc = mvc;
	}

	public static String newKey() {
		return UUID.randomUUID().toString();
	}

	public static String newMobileNumber() {
		return "+639" + ThreadLocalRandom.current().nextInt(100_000_000, 1_000_000_000);
	}

	public MvcTestResult register(String mobileNumber, String fullName, String password) {
		return postJson("/api/users", null,
				"{\"mobileNumber\":\"%s\",\"fullName\":\"%s\",\"password\":\"%s\",\"role\":\"AGENT\"}"
					.formatted(mobileNumber, fullName, password));
	}

	public MvcTestResult login(String mobileNumber, String password) {
		return postJson("/api/login", null,
				"{\"mobileNumber\":\"%s\",\"password\":\"%s\"}".formatted(mobileNumber, password));
	}

	/** Logs in on a device that still has the tokens of earlier logins. */
	public MvcTestResult login(String mobileNumber, String password, String... deviceTokens) {
		return postJson("/api/login", null,
				"{\"mobileNumber\":\"%s\",\"password\":\"%s\",\"deviceTokens\":[\"%s\"]}".formatted(mobileNumber,
						password, String.join("\",\"", deviceTokens)));
	}

	/** @param userAgent what the browser says about itself */
	public MvcTestResult loginWithBrowser(String userAgent, String mobileNumber, String password) {
		return this.mvc.post()
			.uri("/api/login")
			.header("User-Agent", userAgent)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"mobileNumber\":\"%s\",\"password\":\"%s\"}".formatted(mobileNumber, password))
			.exchange();
	}

	public UUID userId(String person) {
		return person(person).id();
	}

	public String tokenOf(String person) {
		return person(person).token();
	}

	public String mobileNumberOf(String person) {
		return person(person).mobileNumber();
	}

	public MvcTestResult lookUpRecipientAs(String person, String mobileNumber) {
		return lookUpRecipientWithToken(tokenOf(person), mobileNumber);
	}

	public MvcTestResult lookUpRecipientWithToken(String token, String mobileNumber) {
		return postJson("/api/recipient-lookups", token, "{\"mobileNumber\":\"%s\"}".formatted(mobileNumber));
	}

	public UUID openAccount(String owner) {
		MvcTestResult result = authorized(this.mvc.post().uri("/api/accounts"), tokenOf(owner)).exchange();
		UUID accountId = UUID.fromString(read(result, "$.id"));
		this.accountOwners.put(accountId, owner);
		return accountId;
	}

	public UUID openAccountWith(String owner, String amount) {
		UUID accountId = openAccount(owner);
		cashIn(newKey(), accountId, amount);
		return accountId;
	}

	/** Cash-in performed by the agent, who is the only one allowed to do it. */
	public MvcTestResult cashIn(String idempotencyKey, UUID accountId, String amount) {
		return cashInWithToken(agentToken(), idempotencyKey, accountId, amount);
	}

	private String agentToken() {
		if (this.agentToken == null) {
			this.agentToken = read(login(AGENT_MOBILE_NUMBER, AGENT_PASSWORD), "$.accessToken");
		}
		return this.agentToken;
	}

	public MvcTestResult reverseCashIn(String idempotencyKey, UUID transactionId) {
		return reverseCashInWithToken(agentToken(), idempotencyKey, transactionId);
	}

	public MvcTestResult reverseCashInWithToken(String token, String idempotencyKey, UUID transactionId) {
		return postJson("/api/cash-ins/" + transactionId + "/reversal", token, idempotencyKey, "{}");
	}

	public MvcTestResult cashOutCodeAs(String person, UUID accountId, String amount) {
		return postJson("/api/cash-out-codes", tokenOf(person),
				"{\"accountId\":\"%s\",\"amount\":\"%s\"}".formatted(accountId, amount));
	}

	/** The agent pays out cash to a customer who shows this code. */
	public MvcTestResult cashOut(String idempotencyKey, String customer, String code) {
		return cashOutWithToken(agentToken(), idempotencyKey, customer, code);
	}

	public MvcTestResult cashOutWithToken(String token, String idempotencyKey, String customer, String code) {
		return postJson("/api/cash-outs", token, idempotencyKey,
				"{\"mobileNumber\":\"%s\",\"code\":\"%s\"}".formatted(mobileNumberOf(customer), code));
	}

	/** The owner of the account asks another person to send money to it. */
	public MvcTestResult askForMoney(String idempotencyKey, UUID accountId, String payer, String amount, String note) {
		return askForMoneyWithToken(tokenOf(this.accountOwners.get(accountId)), idempotencyKey,
				"{\"accountId\":\"%s\",\"mobileNumber\":\"%s\",\"amount\":\"%s\",\"note\":\"%s\"}".formatted(accountId,
						mobileNumberOf(payer), amount, note));
	}

	public MvcTestResult askForMoneyWithToken(String token, String idempotencyKey, String json) {
		return postJson("/api/money-requests", token, idempotencyKey, json);
	}

	/** Paid by the owner of the source account. */
	public MvcTestResult payRequest(String idempotencyKey, String requestId, UUID from) {
		return payRequestAs(this.accountOwners.get(from), idempotencyKey, requestId, from);
	}

	public MvcTestResult payRequestAs(String person, String idempotencyKey, String requestId, UUID from) {
		return postJson("/api/money-requests/" + requestId + "/payment", tokenOf(person), idempotencyKey,
				"{\"fromAccountId\":\"%s\"}".formatted(from));
	}

	public UUID agentId() {
		return UUID.fromString(read(getAsAgent("/api/me"), "$.id"));
	}

	public MvcTestResult getAsAgent(String path) {
		return getWithToken(agentToken(), path);
	}

	public MvcTestResult cashInWithToken(String token, String idempotencyKey, UUID accountId, String amount) {
		return postJson("/api/cash-ins", token, idempotencyKey,
				"{\"accountId\":\"%s\",\"amount\":\"%s\"}".formatted(accountId, amount));
	}

	/** Transfer requested by the owner of the source account. */
	public MvcTestResult transfer(String idempotencyKey, UUID from, UUID to, String amount) {
		return transferAs(this.accountOwners.get(from), idempotencyKey, from, to, amount);
	}

	public MvcTestResult transferWithNote(String idempotencyKey, UUID from, UUID to, String amount, String note) {
		return postJson("/api/transfers", tokenOf(this.accountOwners.get(from)), idempotencyKey,
				"{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":\"%s\",\"note\":\"%s\"}".formatted(from,
						to, amount, note));
	}

	public MvcTestResult transferAs(String person, String idempotencyKey, UUID from, UUID to, String amount) {
		return postJson("/api/transfers", tokenOf(person), idempotencyKey,
				"{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":\"%s\"}".formatted(from, to, amount));
	}

	public MvcTestResult getAs(String person, String path) {
		return getWithToken(tokenOf(person), path);
	}

	public MvcTestResult getWithToken(String token, String path) {
		return authorized(this.mvc.get().uri(path), token).exchange();
	}

	public MvcTestResult postWithToken(String token, String path, String json) {
		return postJson(path, token, json);
	}

	public MvcTestResult deleteWithToken(String token, String path) {
		return authorized(this.mvc.delete().uri(path), token).exchange();
	}

	public String balanceOf(UUID accountId) {
		return read(getAs(this.accountOwners.get(accountId), "/api/accounts/" + accountId), "$.balance");
	}

	public static String read(MvcTestResult result, String path) {
		return JsonPath.read(body(result), path);
	}

	public static String body(MvcTestResult result) {
		try {
			return result.getResponse().getContentAsString();
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private Person person(String name) {
		return this.people.computeIfAbsent(name, (key) -> {
			String mobileNumber = newMobileNumber();
			UUID id = UUID.fromString(read(register(mobileNumber, name, PASSWORD), "$.id"));
			return new Person(id, mobileNumber, read(login(mobileNumber, PASSWORD), "$.accessToken"));
		});
	}

	private MvcTestResult postJson(String path, String token, String json) {
		return postJson(path, token, null, json);
	}

	private MvcTestResult postJson(String path, String token, String idempotencyKey, String json) {
		MockMvcRequestBuilder request = this.mvc.post()
			.uri(path)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json);
		if (idempotencyKey != null) {
			request.header("Idempotency-Key", idempotencyKey);
		}
		return authorized(request, token).exchange();
	}

	private static MockMvcRequestBuilder authorized(MockMvcRequestBuilder request, String token) {
		return (token != null) ? request.header("Authorization", "Bearer " + token) : request;
	}

	private record Person(UUID id, String mobileNumber, String token) {
	}

}
