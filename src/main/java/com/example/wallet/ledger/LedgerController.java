package com.example.wallet.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.example.wallet.account.AccountService;
import com.example.wallet.ledger.LedgerEntryRepository.Counterparty;
import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import com.example.wallet.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class LedgerController {

	/**
	 * No control characters, and no half of a character that takes two, such as an emoji. The database
	 * would change such a half, and then a retry would look like a different request.
	 */
	private static final String STORABLE_TEXT = "[^\\p{Cntrl}\\p{Cs}]*";

	private static final Limit RECENT = Limit.of(5);

	private final LedgerService ledger;

	private final AccountService accounts;

	private final LedgerEntryRepository entries;

	private final DailyLimit dailyLimit;

	LedgerController(LedgerService ledger, AccountService accounts, LedgerEntryRepository entries,
			DailyLimit dailyLimit) {
		this.ledger = ledger;
		this.accounts = accounts;
		this.entries = entries;
		this.dailyLimit = dailyLimit;
	}

	@PostMapping("/transfers")
	@ResponseStatus(HttpStatus.CREATED)
	Receipt transfer(@CurrentUserId UUID userId,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
			@Valid @RequestBody TransferRequest request) {
		String note = (request.note() == null || request.note().isBlank()) ? null : request.note().strip();
		return this.ledger.transfer(userId, idempotencyKey, request.fromAccountId(), request.toAccountId(),
				Money.ofPesos(request.amount()), note);
	}

	@GetMapping("/transfer-limit")
	DailyLimit.Status transferLimit(@CurrentUserId UUID userId) {
		return this.dailyLimit.statusOf(userId, Instant.now());
	}

	@GetMapping("/recent-recipients")
	List<RecipientResponse> recentRecipients(@CurrentUserId UUID userId) {
		return this.entries.findRecentRecipients(userId, RECENT).stream().map(RecipientResponse::from).toList();
	}

	/**
	 * To get the next page, the client passes the last transaction it has. Page numbers would
	 * shift whenever money arrives. The position is a transaction id, because the number of an
	 * entry would reveal how many payments the whole system handles.
	 */
	@GetMapping("/accounts/{id}/entries")
	EntryPage entries(@CurrentUserId UUID userId, @PathVariable UUID id, @RequestParam(required = false) UUID before,
			@RequestParam(defaultValue = "BOTH") Direction direction,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		this.accounts.getOwnedBy(userId, id);
		long beforeId = (before != null) ? this.entries.findId(id, before).orElse(0L) : Long.MAX_VALUE;
		Slice<LedgerEntry> slice = this.entries.findNewestFirst(id, beforeId, direction.least(), direction.most(),
				PageRequest.ofSize(size));
		List<UUID> transactionIds = slice.map((entry) -> entry.getTransaction().getId()).getContent();
		Map<UUID, String> names = this.entries.findCounterparties(id, transactionIds)
			.stream()
			.collect(Collectors.toMap(Counterparty::getTransactionId, (other) -> other.getPerson().maskedName()));
		return new EntryPage(slice.map((entry) -> EntryResponse.from(entry, names)).getContent(), slice.hasNext());
	}

	record TransferRequest(@NotNull UUID fromAccountId, @NotNull UUID toAccountId,
			@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount,
			@Size(max = 100) @Pattern(regexp = STORABLE_TEXT) String note) {
	}

	/** The number is not a secret here: only people whose number the user had to enter are listed. */
	record RecipientResponse(String name, String mobileNumber) {

		static RecipientResponse from(User user) {
			return new RecipientResponse(user.maskedName(), user.getMobileNumber());
		}

	}

	record EntryPage(List<EntryResponse> items, boolean hasNext) {
	}

	/** @param counterparty masked name of the other person, or null for a cash-in */
	record EntryResponse(UUID transactionId, TransactionType type, String counterparty, String note, Money amount,
			Money balanceAfter, Instant createdAt) {

		static EntryResponse from(LedgerEntry entry, Map<UUID, String> names) {
			LedgerTransaction transaction = entry.getTransaction();
			return new EntryResponse(transaction.getId(), transaction.getType(), names.get(transaction.getId()),
					transaction.getNote(), entry.getAmount(), entry.getBalanceAfter(), transaction.getCreatedAt());
		}

	}

}
