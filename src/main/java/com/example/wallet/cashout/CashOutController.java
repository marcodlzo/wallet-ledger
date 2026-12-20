package com.example.wallet.cashout;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.wallet.cashout.CashOutService.NewCode;
import com.example.wallet.cashout.CashOutService.PaidOut;
import com.example.wallet.money.Money;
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
	NewCode createCode(@CurrentUserId UUID userId, @Valid @RequestBody CodeRequest request) {
		return this.cashOuts.createCode(userId, request.accountId(), Money.ofPesos(request.amount()));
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

	record CashOutRequest(@NotNull @Pattern(regexp = User.PH_MOBILE_NUMBER) String mobileNumber,
			@NotNull @Pattern(regexp = "\\d{6}") String code) {
	}

}
