package com.example.wallet.account;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.wallet.money.Money;
import com.example.wallet.security.CurrentUserId;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
class AccountController {

	private final AccountService accounts;

	AccountController(AccountService accounts) {
		this.accounts = accounts;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	AccountResponse open(@CurrentUserId UUID userId) {
		return AccountResponse.from(this.accounts.open(userId));
	}

	@GetMapping
	List<AccountResponse> list(@CurrentUserId UUID userId) {
		return this.accounts.listOwnedBy(userId).stream().map(AccountResponse::from).toList();
	}

	@GetMapping("/{id}")
	AccountResponse get(@CurrentUserId UUID userId, @PathVariable UUID id) {
		return AccountResponse.from(this.accounts.getOwnedBy(userId, id));
	}

	record AccountResponse(UUID id, Money balance, Instant createdAt) {

		static AccountResponse from(Account account) {
			return new AccountResponse(account.getId(), account.getBalance(), account.getCreatedAt());
		}

	}

}
