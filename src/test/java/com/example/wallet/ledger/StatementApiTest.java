package com.example.wallet.ledger;

import static com.example.wallet.WalletApi.body;
import static com.example.wallet.WalletApi.newKey;
import static com.example.wallet.WalletApi.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class StatementApiTest {

	private static final String HEADER = "Date,Time,Details,Note,Amount,Balance,Reference";

	@Autowired
	WalletApi wallet;

	private final YearMonth thisMonth = YearMonth.now(ZoneId.of("Asia/Manila"));

	@Test
	void listsTheEntriesOfTheMonthOldestFirst() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "1500.00");
		UUID ben = this.wallet.openAccount("Statement Ben");
		this.wallet.transferWithNote(newKey(), ana, ben, "120.75", "Lunch, and coffee ☕");

		MvcTestResult statement = statementOf("Statement Ana", ana, this.thisMonth.toString());

		assertThat(statement).hasStatusOk()
			.hasHeader("Content-Type", "text/csv;charset=UTF-8")
			.hasHeader("Content-Disposition",
					"attachment; filename=\"wallet-statement-%s.csv\"".formatted(this.thisMonth));
		List<String> lines = body(statement).lines().toList();
		assertThat(lines).hasSize(3);
		// Excel needs the byte order mark to read the file as UTF-8.
		assertThat(lines.get(0)).isEqualTo("\uFEFF" + HEADER);
		assertThat(lines.get(1)).matches("\\d{4}-\\d{2}-\\d{2},\\d{2}:\\d{2}:\\d{2},Cash in,,1500.00,1500.00,[0-9a-f-]{36}");
		assertThat(lines.get(2)).contains(",Sent to St••• B.,\"Lunch, and coffee ☕\",-120.75,1379.25,");
		assertThat(body(statementOf("Statement Ben", ben, this.thisMonth.toString())))
			.contains(",From St••• A.,\"Lunch, and coffee ☕\",120.75,120.75,");
	}

	@Test
	void describesWhatHappenedAtTheCounter() {
		UUID ana = this.wallet.openAccountWith("Statement Counter", "100.00");
		String wrong = read(this.wallet.cashIn(newKey(), ana, "50.00"), "$.transactionId");
		this.wallet.reverseCashIn(newKey(), UUID.fromString(wrong));
		String code = read(this.wallet.cashOutCodeAs("Statement Counter", ana, "30.00"), "$.code");
		this.wallet.cashOut(newKey(), "Statement Counter", code);

		assertThat(body(statementOf("Statement Counter", ana, this.thisMonth.toString())))
			.contains(",Cash-in taken back,,-50.00,100.00,", ",Cash out,,-30.00,70.00,");
	}

	@Test
	void aNoteCannotRunAsAFormulaInASpreadsheet() {
		UUID sender = this.wallet.openAccountWith("Statement Sender", "100.00");
		UUID target = this.wallet.openAccount("Statement Target");
		this.wallet.transferWithNote(newKey(), sender, target, "1.00", "=1+1");

		assertThat(body(statementOf("Statement Target", target, this.thisMonth.toString()))).contains(",'=1+1,1.00,");
	}

	@Test
	void aMonthWithoutEntriesHasOnlyTheHeader() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		assertThat(body(statementOf("Statement Ana", ana, this.thisMonth.minusMonths(1).toString())))
			.isEqualTo("\uFEFF" + HEADER + "\r\n");
	}

	@Test
	void theStatementOfAnotherUserLooksMissing() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		assertThat(statementOf("Statement Ben", ana, this.thisMonth.toString())).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void rejectsAMonthThatDoesNotExist() {
		UUID ana = this.wallet.openAccountWith("Statement Ana", "100.00");

		assertThat(statementOf("Statement Ana", ana, "2026-13")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	private MvcTestResult statementOf(String person, UUID accountId, String month) {
		return this.wallet.getAs(person, "/api/accounts/%s/statement?month=%s".formatted(accountId, month));
	}

}
