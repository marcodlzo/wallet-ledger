package com.example.wallet.ledger;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Only for agents: see SecurityConfiguration. */
@RestController
@RequestMapping("/api/cash-ins")
class CashInController {

	private final LedgerService ledger;

	CashInController(LedgerService ledger) {
		this.ledger = ledger;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	Receipt cashIn(@CurrentUserId UUID agentId,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
			@Valid @RequestBody CashInRequest request) {
		return this.ledger.cashIn(agentId, idempotencyKey, request.accountId(), Money.ofPesos(request.amount()));
	}

	@PostMapping("/{id}/reversal")
	@ResponseStatus(HttpStatus.CREATED)
	Receipt reverse(@CurrentUserId UUID agentId, @PathVariable UUID id,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey) {
		return this.ledger.reverseCashIn(agentId, idempotencyKey, id);
	}

	record CashInRequest(@NotNull UUID accountId,
			@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount) {
	}

}
