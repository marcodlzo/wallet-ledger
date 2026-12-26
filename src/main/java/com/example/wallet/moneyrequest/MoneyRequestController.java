package com.example.wallet.moneyrequest;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.wallet.ledger.Receipt;
import com.example.wallet.money.Money;
import com.example.wallet.moneyrequest.MoneyRequestService.RequestDetails;
import com.example.wallet.moneyrequest.MoneyRequestService.RequestLists;
import com.example.wallet.security.CurrentUserId;
import com.example.wallet.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/money-requests")
class MoneyRequestController {

	/**
	 * No control characters, and no half of a character that takes two, such as an emoji. The database
	 * would change such a half, and then a retry would look like a different request.
	 */
	private static final String STORABLE_TEXT = "[^\\p{Cntrl}\\p{Cs}]*";

	private final MoneyRequestService requests;

	private final BlockService blocks;

	MoneyRequestController(MoneyRequestService requests, BlockService blocks) {
		this.requests = requests;
		this.blocks = blocks;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	RequestDetails ask(@CurrentUserId UUID userId,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
			@Valid @RequestBody AskRequest request) {
		String note = (request.note() == null || request.note().isBlank()) ? null : request.note().strip();
		return this.requests.ask(userId, idempotencyKey, request.accountId(), request.mobileNumber(),
				Money.ofPesos(request.amount()), note);
	}

	@GetMapping
	RequestLists list(@CurrentUserId UUID userId) {
		return this.requests.listFor(userId);
	}

	/** For the person who was asked. */
	@PostMapping("/{id}/payment")
	@ResponseStatus(HttpStatus.CREATED)
	Receipt pay(@CurrentUserId UUID userId, @PathVariable UUID id,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
			@Valid @RequestBody RequestPayment payment) {
		return this.requests.pay(userId, idempotencyKey, id, payment.fromAccountId());
	}

	/** For the person who was asked. */
	@PostMapping("/{id}/decline")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void decline(@CurrentUserId UUID userId, @PathVariable UUID id) {
		this.requests.decline(userId, id);
	}

	/** For the person who was asked. Blocks the one who asked. */
	@PostMapping("/{id}/block")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void block(@CurrentUserId UUID userId, @PathVariable UUID id) {
		this.blocks.blockRequesterOf(userId, id);
	}

	/** For the person who asked. */
	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void cancel(@CurrentUserId UUID userId, @PathVariable UUID id) {
		this.requests.cancel(userId, id);
	}

	record AskRequest(@NotNull UUID accountId, @NotNull @Pattern(regexp = User.PH_MOBILE_NUMBER) String mobileNumber,
			@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount,
			@Size(max = 100) @Pattern(regexp = STORABLE_TEXT) String note) {
	}

	record RequestPayment(@NotNull UUID fromAccountId) {
	}

}
