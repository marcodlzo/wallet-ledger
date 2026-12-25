package com.example.wallet.cashout;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.wallet.cashout.CashOutService.NewCode;
import com.example.wallet.cashout.CashOutService.OpenCode;
import com.example.wallet.cashout.CashOutService.PaidOut;
import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentSessionId;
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
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CashOutController {

	private final CashOutService cashOuts;

	CashOutController(CashOutService cashOuts) {
		this.cashOuts = cashOuts;
	}

	/** For the customer. A new code replaces the one before it. */
	@PostMapping("/api/cash-out-codes")
	@ResponseStatus(HttpStatus.CREATED)
	NewCode createCode(@CurrentUserId UUID userId, @CurrentSessionId UUID sessionId,
			@Valid @RequestBody CodeRequest request) {
		return this.cashOuts.createCode(userId, sessionId, request.accountId(), Money.ofPesos(request.amount()));
	}

	/** Lets the customer find the code that still works, but never its digits. Without one, the answer is empty. */
	@GetMapping("/api/cash-out-codes")
	ResponseEntity<OpenCode> openCode(@CurrentUserId UUID userId) {
		return this.cashOuts.findOpenCode(userId)
			.map(ResponseEntity::ok)
			.orElseGet(() -> ResponseEntity.noContent().build());
	}

	/** Lets the customer see that the agent used the code, so they know that cash is due. */
	@GetMapping("/api/cash-out-codes/{id}")
	ResponseEntity<CodeStatus> status(@CurrentUserId UUID userId, @PathVariable UUID id) {
		return ResponseEntity.of(this.cashOuts.statusOf(id, userId).map(CodeStatus::new));
	}

	/** Cancels the code of the customer. There is never more than one that works. */
	@DeleteMapping("/api/cash-out-codes")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void cancelCode(@CurrentUserId UUID userId) {
		this.cashOuts.cancelCode(userId);
	}

	/** Only for agents: see SecurityConfiguration. */
	@PostMapping("/api/cash-outs")
	@ResponseStatus(HttpStatus.CREATED)
	PaidOut cashOut(@CurrentUserId UUID agentId,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
			@Valid @RequestBody CashOutRequest request) {
		return this.cashOuts.cashOut(agentId, idempotencyKey, request.mobileNumber(), request.code());
	}

	record CodeRequest(@NotNull UUID accountId,
			@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount) {
	}

	record CodeStatus(CashOutCode.Status status) {
	}

	record CashOutRequest(@NotNull @Pattern(regexp = User.PH_MOBILE_NUMBER) String mobileNumber,
			@NotNull @Pattern(regexp = "\\d{6}") String code) {
	}

}
