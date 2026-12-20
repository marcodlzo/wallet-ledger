package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.example.wallet.money.Money;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Many customers pay at the same time, with real HTTP requests, for a fixed time. Prints how
 * fast that goes, and then checks that the ledger is still right. The normal tests leave it
 * out, see pom.xml. Run it with {@code -Dtest=LoadTest}, and change it with
 * {@code -Dload.customers=50 -Dload.seconds=30}.
 */
@Tag("load")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "wallet.agent.mobile-number=" + WalletApi.AGENT_MOBILE_NUMBER,
				"wallet.agent.password=" + WalletApi.AGENT_PASSWORD,
				// These stop one customer from doing what a thousand would do. Here, few stand in for many.
				"wallet.limits.daily-transfer=1000000000", "wallet.limits.cash-out-codes=1000000000" })
@Import(TestcontainersConfiguration.class)
class LoadTest {

	private static final int CUSTOMERS = Integer.getInteger("load.customers", 50);

	/** For transfers, and then again for the counter. */
	private static final Duration TIME = Duration.ofSeconds(Integer.getInteger("load.seconds", 30));

	/** Java gets faster while it runs. The first seconds would make the result look worse than it is. */
	private static final Duration WARM_UP = Duration.ofSeconds(5);

	/** Far more than anyone can spend here, so no payment is refused. */
	private static final Money FIRST_CASH_IN = Money.ofPesos(new BigDecimal("1000000"));

	private static final int MOST_CENTAVOS = 10_000;

	private static final int MOST_ATTEMPTS = 5;

	private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	/** Every payment that the server confirmed. */
	private final Map<UUID, Payment> confirmed = new ConcurrentHashMap<>();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	private String agentToken;

	private List<Customer> customers;

	@Test
	void theLedgerIsRightAfterManyPaymentsAtOnce() throws Exception {
		this.agentToken = logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		this.customers = inParallel(IntStream.range(0, CUSTOMERS).boxed().toList(), this::newCustomer);

		Timings ignored = new Timings("warm-up");
		Timings transfers = new Timings("transfer");
		repeat(WARM_UP, (customer) -> transfer(customer, ignored));
		Duration transferTime = repeat(TIME, (customer) -> transfer(customer, transfers));

		Timings cashIns = new Timings("cash-in");
		Timings codes = new Timings("cash-out code");
		Timings cashOuts = new Timings("cash-out");
		repeat(WARM_UP, (customer) -> visitCounter(customer, ignored, ignored, ignored));
		Duration counterTime = repeat(TIME, (customer) -> visitCounter(customer, cashIns, codes, cashOuts));

		System.out.println(String.join(System.lineSeparator(), "",
				"Load test: %d customers at once, %d seconds for each part, %d processors".formatted(CUSTOMERS,
						TIME.toSeconds(), Runtime.getRuntime().availableProcessors()),
				"Part 1, everyone sends money to random people:", "  " + transfers.summary(transferTime),
				"Part 2, everyone cashes in and out at the counter:", "  " + cashIns.summary(counterTime),
				"  " + codes.summary(counterTime), "  " + cashOuts.summary(counterTime), ""));

		assertThat(List.of(transfers, cashIns, cashOuts)).allMatch((timings) -> timings.count() > 0);
		noPaymentIsMissingOrDoubled();
		everyCustomerHasTheirMoney();
		theLedgerAddsUp();
		System.out.println("The ledger is right after " + this.confirmed.size() + " payments.");
	}

	private Customer newCustomer(int number) {
		String mobileNumber = "+639" + (100_000_000 + number);
		send("/api/users", null, null, """
				{"mobileNumber":"%s","fullName":"Load Customer","password":"%s"}""".formatted(mobileNumber,
				WalletApi.PASSWORD));
		String token = logIn(mobileNumber, WalletApi.PASSWORD);
		UUID account = UUID.fromString(JsonPath.read(send("/api/accounts", token, null, "").body(), "$.id"));
		Customer customer = new Customer(mobileNumber, token, account, new AtomicLong());
		cashIn(customer, FIRST_CASH_IN, new Timings("first cash-in"));
		return customer;
	}

	private String logIn(String mobileNumber, String password) {
		return JsonPath.read(send("/api/login", null, null, """
				{"mobileNumber":"%s","password":"%s"}""".formatted(mobileNumber, password)).body(), "$.accessToken");
	}

	private void transfer(Customer sender, Timings timings) {
		Customer recipient = someoneElse(sender);
		Money amount = randomAmount();
		if (pay("TRANSFER", "/api/transfers", sender.token(), """
				{"fromAccountId":"%s","toAccountId":"%s","amount":"%s"}""".formatted(sender.account(),
				recipient.account(), amount), amount, timings)) {
			sender.add(amount.negated());
			recipient.add(amount);
		}
	}

	private void visitCounter(Customer customer, Timings cashIns, Timings codes, Timings cashOuts) {
		cashIn(customer, randomAmount(), cashIns);
		cashOut(customer, randomAmount(), codes, cashOuts);
	}

	private void cashIn(Customer customer, Money amount, Timings timings) {
		if (pay("CASH_IN", "/api/cash-ins", this.agentToken, """
				{"accountId":"%s","amount":"%s"}""".formatted(customer.account(), amount), amount, timings)) {
			customer.add(amount);
		}
	}

	private void cashOut(Customer customer, Money amount, Timings codes, Timings cashOuts) {
		HttpResponse<String> code = sendUntilAnswered("/api/cash-out-codes", customer.token(), null, """
				{"accountId":"%s","amount":"%s"}""".formatted(customer.account(), amount), codes);
		if (code.statusCode() != 201) {
			return;
		}
		if (pay("CASH_OUT", "/api/cash-outs", this.agentToken, """
				{"mobileNumber":"%s","code":"%s"}""".formatted(customer.mobileNumber(),
				JsonPath.<String>read(code.body(), "$.code")), amount, cashOuts)) {
			customer.add(amount.negated());
		}
	}

	/** Returns whether the money moved. One in ten is sent again, like a phone that missed the answer does. */
	private boolean pay(String type, String path, String token, String json, Money amount, Timings timings) {
		String key = WalletApi.newKey();
		HttpResponse<String> response = sendUntilAnswered(path, token, key, json, timings);
		if (response.statusCode() != 201) {
			return false;
		}
		UUID id = transactionId(response);
		assertThat(this.confirmed.put(id, new Payment(type, amount.centavos())))
			.as("another payment with the receipt %s", id)
			.isNull();
		if (ThreadLocalRandom.current().nextInt(10) == 0) {
			assertThat(transactionId(sendUntilAnswered(path, token, key, json, new Timings("retry"))))
				.as("receipt of a retry")
				.isEqualTo(id);
		}
		return true;
	}

	/**
	 * After a server error or no answer, nobody knows whether the money moved. So the same
	 * request is sent again with the same key, like the web page does.
	 */
	private HttpResponse<String> sendUntilAnswered(String path, String token, String key, String json,
			Timings timings) {
		long start = System.nanoTime();
		for (int attempt = 1; attempt <= MOST_ATTEMPTS; attempt++) {
			try {
				HttpResponse<String> response = this.http.send(request(path, token, key, json),
						BodyHandlers.ofString());
				if (response.statusCode() < 300) {
					timings.add(Duration.ofNanos(System.nanoTime() - start));
					return response;
				}
				timings.addError(String.valueOf(response.statusCode()));
				if (response.statusCode() < 500) {
					return response;
				}
			}
			catch (IOException ex) {
				timings.addError("no answer");
			}
			catch (InterruptedException ex) {
				throw new IllegalStateException(ex);
			}
		}
		throw new AssertionError("No clear answer from %s after %d attempts".formatted(path, MOST_ATTEMPTS));
	}

	/** For the preparation, where everything has to work. */
	private HttpResponse<String> send(String path, String token, String key, String json) {
		HttpResponse<String> response = sendUntilAnswered(path, token, key, json, new Timings("preparation"));
		assertThat(response.statusCode()).as("%s: %s", path, response.body()).isBetween(200, 299);
		return response;
	}

	private HttpRequest request(String path, String token, String key, String json) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
			.timeout(Duration.ofMinutes(1))
			.header("Content-Type", "application/json")
			.POST(BodyPublishers.ofString(json));
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		if (key != null) {
			request.header("Idempotency-Key", key);
		}
		return request.build();
	}

	private static UUID transactionId(HttpResponse<String> response) {
		return UUID.fromString(JsonPath.read(response.body(), "$.transactionId"));
	}

	private Customer someoneElse(Customer customer) {
		Customer other = customer;
		while (other == customer) {
			other = this.customers.get(ThreadLocalRandom.current().nextInt(this.customers.size()));
		}
		return other;
	}

	private static Money randomAmount() {
		return new Money(ThreadLocalRandom.current().nextInt(1, MOST_CENTAVOS + 1));
	}

	private void noPaymentIsMissingOrDoubled() {
		Map<UUID, Payment> recorded = this.jdbc.sql("SELECT id, type, amount FROM ledger_transactions")
			.query((row, i) -> Map.entry(row.getObject("id", UUID.class),
					new Payment(row.getString("type"), row.getLong("amount"))))
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

		assertThat(recorded).as("recorded payments").isEqualTo(this.confirmed);
	}

	/** Compares with what the customers counted themselves, not with the entries. */
	private void everyCustomerHasTheirMoney() {
		Map<UUID, Long> balances = this.jdbc.sql("SELECT id, balance FROM accounts WHERE type = 'USER'")
			.query((row, i) -> Map.entry(row.getObject("id", UUID.class), row.getLong("balance")))
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

		assertThat(balances).as("balances")
			.isEqualTo(this.customers.stream()
				.collect(Collectors.toMap(Customer::account, (customer) -> customer.centavos().get())));
	}

	private void theLedgerAddsUp() {
		assertThat(this.jdbc.sql("""
				SELECT a.id FROM accounts a
				WHERE a.balance <> (SELECT coalesce(sum(e.amount), 0) FROM ledger_entries e WHERE e.account_id = a.id)
				""").query(UUID.class).list()).as("accounts that do not equal their entries").isEmpty();
		assertThat(this.jdbc.sql("""
				SELECT t.id FROM ledger_transactions t LEFT JOIN ledger_entries e ON e.transaction_id = t.id
				GROUP BY t.id HAVING count(e.id) <> 2 OR sum(e.amount) <> 0
				""").query(UUID.class).list()).as("transactions that do not sum to zero").isEmpty();
		assertThat(this.jdbc.sql("SELECT sum(balance) FROM accounts").query(Long.class).single())
			.as("total of all accounts")
			.isZero();
	}

	/** Everyone does this again and again until the time is over. Returns how long it really took. */
	private Duration repeat(Duration time, Consumer<Customer> action) throws Exception {
		long start = System.nanoTime();
		inParallel(this.customers, (customer) -> {
			while (System.nanoTime() - start < time.toNanos()) {
				action.accept(customer);
			}
			return customer;
		});
		return Duration.ofNanos(System.nanoTime() - start);
	}

	private static <T, R> List<R> inParallel(List<T> items, Task<T, R> task) throws Exception {
		try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<R>> futures = new ArrayList<>();
			for (T item : items) {
				futures.add(executor.submit(() -> task.run(item)));
			}
			List<R> results = new ArrayList<>();
			for (Future<R> future : futures) {
				results.add(future.get());
			}
			return results;
		}
	}

	private interface Task<T, R> {

		R run(T item);

	}

	private record Payment(String type, long centavos) {
	}

	/** @param centavos what should be in the account, counted from the answers of the server */
	private record Customer(String mobileNumber, String token, UUID account, AtomicLong centavos) {

		void add(Money change) {
			this.centavos.addAndGet(change.centavos());
		}

	}

}
