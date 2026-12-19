package com.example.wallet.user;

import java.util.UUID;

import com.example.wallet.security.CurrentSessionId;
import com.example.wallet.security.CurrentUserId;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class SessionController {

	private final SessionService sessions;

	SessionController(SessionService sessions) {
		this.sessions = sessions;
	}

	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void logOut(@CurrentUserId UUID userId, @CurrentSessionId UUID sessionId) {
		this.sessions.close(userId, sessionId);
	}

}
