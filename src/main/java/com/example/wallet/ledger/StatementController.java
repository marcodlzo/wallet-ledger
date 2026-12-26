package com.example.wallet.ledger;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.example.wallet.account.AccountService;
import com.example.wallet.ledger.LedgerEntryRepository.EntryRange;
import com.example.wallet.ledger.LedgerEntryRepository.StatementLine;
import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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

	/**
	 * A long statement does not fit in memory, so it is read and sent in parts. No database connection is
	 * in use while a slow client receives a part. If anything fails before the first part is sent, the
	 * client gets a normal error. After that, Tomcat breaks off the connection, so that half a statement
	 * does not look like a whole one.
	 *
	 * <p>The last entry is chosen at the start, so a payment that arrives during the download is left out. All
	 * parts together still show one moment: a payment locks the account until it commits, so the entries of
	 * one account become visible in the order of their ids, and none can appear between those of a part.
	 */
	@GetMapping("/api/accounts/{id}/statement")
	@ApiResponse(responseCode = "200",
			content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
	void statement(@CurrentUserId UUID userId, @PathVariable UUID id, @RequestParam YearMonth month,
			HttpServletResponse response) throws IOException {
		this.accounts.getOwnedBy(userId, id);
		long lastId = 0;
		List<StatementLine> part = List.of();
		if (ManilaTime.canBeStored(month.atDay(1))) {
			EntryRange range = this.entries.findRange(id, ManilaTime.startOf(month.atDay(1)),
					ManilaTime.startOf(month.plusMonths(1).atDay(1)));
			lastId = range.getLastId();
			part = this.entries.findOldestFirst(id, range.getFirstId(), lastId);
		}

		response.setContentType(CSV.toString());
		response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
			.filename("wallet-statement-%s.csv".formatted(month))
			.build()
			.toString());
		OutputStream out = response.getOutputStream();
		write(out, Csv.BYTE_ORDER_MARK
				+ Csv.line("Date", "Time", "Details", "Note", "Amount", "Balance", "Reference"));
		while (!part.isEmpty()) {
			write(out, toCsv(part, month));
			part = this.entries.findOldestFirst(id, part.getLast().getEntryId() + 1, lastId);
		}
	}

	private static void write(OutputStream out, String text) throws IOException {
		out.write(text.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * A payment gets its time before it waits for the account, so around midnight one of the next month
	 * can have a lower id than the last one of this month.
	 */
	private static String toCsv(List<StatementLine> lines, YearMonth month) {
		return lines.stream()
			.filter((line) -> YearMonth.from(ManilaTime.of(line.getCreatedAt())).equals(month))
			.map(StatementController::toCsv)
			.collect(Collectors.joining());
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
