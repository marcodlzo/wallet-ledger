package com.example.wallet.ledger;

import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.example.wallet.account.AccountService;
import com.example.wallet.ledger.LedgerEntryRepository.StatementLine;
import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A month of entries as a file for a spreadsheet. */
@RestController
class StatementController {

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private final AccountService accounts;

	private final LedgerEntryRepository entries;

	StatementController(AccountService accounts, LedgerEntryRepository entries) {
		this.accounts = accounts;
		this.entries = entries;
	}

	@GetMapping("/api/accounts/{id}/statement")
	ResponseEntity<String> statement(@CurrentUserId UUID userId, @PathVariable UUID id, @RequestParam YearMonth month) {
		this.accounts.getOwnedBy(userId, id);
		String lines = entriesOf(id, month).stream()
			.map(StatementController::toCsv)
			.collect(Collectors.joining());
		ContentDisposition file = ContentDisposition.attachment()
			.filename("wallet-statement-%s.csv".formatted(month))
			.build();
		return ResponseEntity.ok()
			.contentType(CSV)
			.header(HttpHeaders.CONTENT_DISPOSITION, file.toString())
			.body(Csv.BYTE_ORDER_MARK + Csv.line("Date", "Time", "Details", "Note", "Amount", "Balance", "Reference")
					+ lines);
	}

	private List<StatementLine> entriesOf(UUID accountId, YearMonth month) {
		if (!ManilaTime.canBeStored(month.atDay(1))) {
			return List.of();
		}
		return this.entries.findOldestFirst(accountId, ManilaTime.startOf(month.atDay(1)),
				ManilaTime.startOf(month.plusMonths(1).atDay(1)));
	}

	private static String toCsv(StatementLine line) {
		ZonedDateTime time = ManilaTime.of(line.getCreatedAt());
		return Csv.line(time.toLocalDate(), TIME.format(time), describe(line), line.getNote(),
				new Money(line.getAmount()), new Money(line.getBalanceAfter()), line.getTransactionId());
	}

	private static String describe(StatementLine line) {
		return switch (line.getType()) {
			case CASH_IN -> "Cash in";
			case REVERSAL -> "Cash-in taken back";
			case CASH_OUT -> "Cash out";
			case TRANSFER -> ((line.getAmount() < 0) ? "Sent to " : "From ") + line.getPerson().maskedName();
		};
	}

}
