package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class RecentRecipientsApiTest {

	@Autowired
	WalletApi wallet;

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

	private void pay(UUID from, UUID to) {
		this.wallet.transfer(newKey(), from, to, "1.00");
	}

	private List<Object> recentRecipientsOf(String person, String path) {
		return JsonPath.read(WalletApi.body(this.wallet.getAs(person, "/api/recent-recipients")), path);
	}

}
