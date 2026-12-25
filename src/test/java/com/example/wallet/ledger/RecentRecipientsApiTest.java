package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class RecentRecipientsApiTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void listsEachPersonOnceStartingWithTheLastOnePaid() {
		UUID sender = this.wallet.openAccountWith("Recent Sender", "100.00");
		UUID ana = this.wallet.openAccount("Recent Ana");
		UUID ben = this.wallet.openAccount("Recent Ben");
		pay(sender, ana);
		pay(sender, ben);
		pay(sender, ana);

		assertThat(recentRecipientsOf("Recent Sender", "$[*].mobileNumber"))
			.containsExactly(this.wallet.mobileNumberOf("Recent Ana"), this.wallet.mobileNumberOf("Recent Ben"));
		assertThat(recentRecipientsOf("Recent Sender", "$[*].name")).containsExactly("Re••• A.", "Re••• B.");
	}

	@Test
	void leavesOutPeopleWhoOnlySentMoneyToTheUser() {
		UUID payer = this.wallet.openAccountWith("Recent Payer", "100.00");
		pay(payer, this.wallet.openAccountWith("Recent Payee", "100.00"));

		assertThat(recentRecipientsOf("Recent Payee", "$[*]")).isEmpty();
	}

	@Test
	void leavesOutTheOwnAccountsOfTheUser() {
		UUID first = this.wallet.openAccountWith("Recent Saver", "100.00");
		pay(first, this.wallet.openAccount("Recent Saver"));

		assertThat(recentRecipientsOf("Recent Saver", "$[*]")).isEmpty();
	}

	@Test
	void showsAtMostFivePeople() {
		UUID sender = this.wallet.openAccountWith("Recent Spender", "100.00");
		IntStream.range(0, 6).forEach((i) -> pay(sender, this.wallet.openAccount("Recent Friend" + i)));

		assertThat(recentRecipientsOf("Recent Spender", "$[*]")).hasSize(5);
	}

	/** The payer only saw a masked name, so the list must not reveal the number. */
	@Test
	void leavesOutPeopleWhoWereOnlyPaidForARequest() {
		UUID payer = this.wallet.openAccountWith("Recent Asked", "100.00");
		UUID requester = this.wallet.openAccount("Recent Requester");
		String request = read(this.wallet.askForMoney(newKey(), requester, "Recent Asked", "1.00", "Merienda"), "$.id");
		assertThat(this.wallet.payRequest(newKey(), request, payer)).hasStatus(HttpStatus.CREATED);

		assertThat(recentRecipientsOf("Recent Asked", "$[*]")).isEmpty();

		// The note looks like the id of a request, but this person typed the number.
		this.wallet.transferWithNote(newKey(), payer, requester, "1.00", UUID.randomUUID().toString());

		assertThat(recentRecipientsOf("Recent Asked", "$[*].mobileNumber"))
			.containsExactly(this.wallet.mobileNumberOf("Recent Requester"));
	}

	/** They don't say whether they paid a request, but their fingerprint ends with its id. */
	@Test
	void leavesOutRequestsThatWerePaidBeforeTheLedgerRecordedIt() {
		UUID payer = this.wallet.openAccountWith("Recent Old Payer", "100.00");
		UUID requester = this.wallet.openAccount("Recent Old Requester");
		insertOldTransfer(payer, "Recent Old Payer", requester, ":Merienda:" + UUID.randomUUID());
		insertOldTransfer(payer, "Recent Old Payer", requester, ":" + UUID.randomUUID());

		assertThat(recentRecipientsOf("Recent Old Payer", "$[*]")).isEmpty();

		insertOldTransfer(payer, "Recent Old Payer", requester, "");

		assertThat(recentRecipientsOf("Recent Old Payer", "$[*]")).hasSize(1);
	}

	/** Someone with a long history does not wait until all of it is read. Payments of requests don't use up the 200. */
	@Test
	void onlyTheLastTwoHundredTransfersCount() {
		UUID sender = this.wallet.openAccountWith("Recent Regular", "1000.00");
		UUID longAgo = this.wallet.openAccount("Recent Long Ago");
		UUID shop = this.wallet.openAccount("Recent Shop");
		insertOldTransfer(sender, "Recent Regular", longAgo, "");
		IntStream.range(0, 199).forEach((i) -> insertOldTransfer(sender, "Recent Regular", shop, ""));
		insertOldTransfer(sender, "Recent Regular", shop, ":" + UUID.randomUUID());

		assertThat(recentRecipientsOf("Recent Regular", "$[*].mobileNumber"))
			.containsExactly(this.wallet.mobileNumberOf("Recent Shop"), this.wallet.mobileNumberOf("Recent Long Ago"));

		pay(sender, shop);

		assertThat(recentRecipientsOf("Recent Regular", "$[*].mobileNumber"))
			.containsExactly(this.wallet.mobileNumberOf("Recent Shop"));
	}

	/** @param fingerprintEnd what the fingerprint contained after the amount */
	private void insertOldTransfer(UUID from, String payer, UUID to, String fingerprintEnd) {
		UUID id = UUID.randomUUID();
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.sql("""
					INSERT INTO ledger_transactions
					    (id, type, amount, requested_by, idempotency_key, request_fingerprint)
					VALUES (?, 'TRANSFER', 100, ?, ?, ?)
					""")
				.params(id, this.wallet.userId(payer), newKey(),
						"TRANSFER:" + from + ":" + to + ":100" + fingerprintEnd)
				.update();
			insertEntry(id, from, -100);
			insertEntry(id, to, 100);
		});
	}

	private void insertEntry(UUID transactionId, UUID accountId, long amount) {
		this.jdbc.sql("""
				WITH changed AS (UPDATE accounts SET balance = balance + ? WHERE id = ? RETURNING id, balance)
				INSERT INTO ledger_entries (transaction_id, account_id, amount, balance_after)
				SELECT ?, id, ?, balance FROM changed
				""").params(amount, accountId, transactionId, amount).update();
	}

	private void pay(UUID from, UUID to) {
		this.wallet.transfer(newKey(), from, to, "1.00");
	}

	private List<Object> recentRecipientsOf(String person, String path) {
		return JsonPath.read(WalletApi.body(this.wallet.getAs(person, "/api/recent-recipients")), path);
	}

}
