package com.example.wallet.user;

import java.util.UUID;

import com.example.wallet.user.AccessTokens.AccessToken;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class UserController {

	private static final String PH_MOBILE_NUMBER = "\\+639\\d{9}";

	private static final String NO_CONTROL_CHARACTERS = "\\P{Cntrl}*";

	private final UserService users;

	UserController(UserService users) {
		this.users = users;
	}

	@PostMapping("/users")
	@ResponseStatus(HttpStatus.CREATED)
	UserResponse register(@Valid @RequestBody RegisterRequest request) {
		User user = this.users.register(request.mobileNumber(), request.fullName(), request.password());
		return new UserResponse(user.getId(), user.getMobileNumber(), user.getFullName());
	}

	@PostMapping("/login")
	AccessToken login(@Valid @RequestBody LoginRequest request) {
		return this.users.login(request.mobileNumber(), request.password());
	}

	record RegisterRequest(@NotNull @Pattern(regexp = PH_MOBILE_NUMBER) String mobileNumber,
			@NotBlank @Size(max = 100) @Pattern(regexp = NO_CONTROL_CHARACTERS) String fullName,
			@NotNull @Size(min = 12, max = 64) String password) {
	}

	record LoginRequest(@NotNull @Pattern(regexp = PH_MOBILE_NUMBER) String mobileNumber,
			@NotNull @Size(max = 64) String password) {
	}

	record UserResponse(UUID id, String mobileNumber, String fullName) {
	}

}
