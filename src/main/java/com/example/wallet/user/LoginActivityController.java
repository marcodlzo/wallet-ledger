package com.example.wallet.user;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.wallet.security.CurrentUserId;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LoginActivityController {

	private final LoginActivityService activity;

	LoginActivityController(LoginActivityService activity) {
		this.activity = activity;
	}

	@GetMapping("/api/login-activity")
	List<LoginAttemptResponse> list(@CurrentUserId UUID userId) {
		return this.activity.listRecent(userId)
			.stream()
			.map((attempt) -> new LoginAttemptResponse(attempt.isSuccessful(), attempt.getDevice(),
					attempt.isKnownDevice(), attempt.getAttemptedAt()))
			.toList();
	}

	/**
	 * @param device what the browser says about itself. A stranger can make it say anything.
	 * @param knownDevice whether the user had logged in on this device before
	 */
	record LoginAttemptResponse(boolean successful, String device, boolean knownDevice, Instant attemptedAt) {
	}

}
