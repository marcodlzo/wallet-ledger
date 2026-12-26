package com.example.wallet.user;

import java.util.List;
import java.util.UUID;

import com.example.wallet.security.CurrentSessionId;
import com.example.wallet.security.CurrentUserId;
import com.example.wallet.user.LoginService.NewLogin;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class UserController {

	/**
	 * No control characters, and no half of a character that takes two, such as an emoji. The database
	 * would change such a half.
	 */
	private static final String STORABLE_TEXT = "[^\\p{Cntrl}\\p{Cs}]*";

	private final UserService users;

	private final LoginService logins;

	UserController(UserService users, LoginService logins) {
		this.users = users;
		this.logins = logins;
	}

	@PostMapping("/users")
	@ResponseStatus(HttpStatus.CREATED)
	UserResponse register(@Valid @RequestBody RegisterRequest request) {
		return UserResponse.from(this.users.register(request.mobileNumber(), request.fullName(), request.password()));
	}

	@GetMapping("/me")
	UserResponse profile(@CurrentUserId UUID userId) {
		return UserResponse.from(this.users.get(userId));
	}

	@PostMapping("/login")
	NewLogin login(@Valid @RequestBody LoginRequest request,
			@RequestHeader(name = HttpHeaders.USER_AGENT, defaultValue = "Unknown device") String userAgent) {
		return this.logins.login(request.mobileNumber(), request.password(), userAgent, request.deviceTokens());
	}

	@PostMapping("/me/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePassword(@CurrentUserId UUID userId, @CurrentSessionId UUID sessionId,
			@Valid @RequestBody ChangePasswordRequest request) {
		this.logins.changePassword(userId, sessionId, request.currentPassword(), request.newPassword());
	}

	record ChangePasswordRequest(@NotNull @Size(max = User.MAX_PASSWORD_LENGTH) String currentPassword,
			@NotNull @Size(min = User.MIN_PASSWORD_LENGTH, max = User.MAX_PASSWORD_LENGTH) String newPassword) {
	}

	record RegisterRequest(@NotNull @Pattern(regexp = User.PH_MOBILE_NUMBER) String mobileNumber,
			@NotBlank @Size(max = 100) @Pattern(regexp = STORABLE_TEXT) String fullName,
			@NotNull @Size(min = User.MIN_PASSWORD_LENGTH, max = User.MAX_PASSWORD_LENGTH) String password) {
	}

	record LoginRequest(@NotNull @Pattern(regexp = User.PH_MOBILE_NUMBER) String mobileNumber,
			@NotNull @Size(max = User.MAX_PASSWORD_LENGTH) String password,
			@Size(max = 5) List<@NotNull @Size(max = 100) String> deviceTokens) {

		LoginRequest {
			deviceTokens = (deviceTokens != null) ? deviceTokens : List.of();
		}

	}

	record UserResponse(UUID id, String mobileNumber, String fullName, Role role) {

		static UserResponse from(User user) {
			return new UserResponse(user.getId(), user.getMobileNumber(), user.getFullName(), user.getRole());
		}

	}

}
