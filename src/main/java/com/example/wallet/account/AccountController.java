package com.example.wallet.account;

import java.time.Instant;
import java.util.UUID;

import com.example.wallet.money.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
	AccountResponse open(@Valid @RequestBody OpenAccountRequest request) {
		return AccountResponse.from(this.accounts.open(request.ownerName()));
	}

	@GetMapping("/{id}")
	AccountResponse get(@PathVariable UUID id) {
		return AccountResponse.from(this.accounts.getUserAccount(id));
	}

	record OpenAccountRequest(@NotBlank @Size(max = 100) String ownerName) {
	}

	record AccountResponse(UUID id, String ownerName, Money balance, Instant createdAt) {

		static AccountResponse from(Account account) {
			return new AccountResponse(account.getId(), account.getOwnerName(), account.getBalance(),
					account.getCreatedAt());
		}

	}

}
