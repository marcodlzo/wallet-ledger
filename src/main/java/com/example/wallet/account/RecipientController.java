package com.example.wallet.account;

import java.util.UUID;

import com.example.wallet.account.AccountService.Recipient;
import com.example.wallet.security.CurrentUserId;
import com.example.wallet.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Lets a payer check who owns a mobile number before sending money to it. */
@RestController
class RecipientController {

	private final AccountService accounts;

	RecipientController(AccountService accounts) {
		this.accounts = accounts;
	}

	/** A POST, so the mobile number stays out of URLs, and out of the logs that record them. */
	@PostMapping("/api/recipient-lookups")
	Recipient lookUp(@CurrentUserId UUID userId, @Valid @RequestBody LookupRequest request) {
		return this.accounts.findRecipient(userId, request.mobileNumber());
	}

	record LookupRequest(@NotNull @Pattern(regexp = User.PH_MOBILE_NUMBER) String mobileNumber) {
	}

}
