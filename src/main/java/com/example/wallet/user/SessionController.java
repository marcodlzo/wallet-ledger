package com.example.wallet.user;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.wallet.security.CurrentSessionId;
import com.example.wallet.security.CurrentUserId;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
		this.sessions.logOut(userId, sessionId);
	}

	@GetMapping("/sessions")
	List<SessionResponse> list(@CurrentUserId UUID userId, @CurrentSessionId UUID currentSessionId) {
		return this.sessions.listOpen(userId)
			.stream()
			.map((session) -> new SessionResponse(session.getId(), session.getDevice(), session.getCreatedAt(),
					session.getId().equals(currentSessionId)))
			.toList();
	}

	@DeleteMapping("/sessions/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void close(@CurrentUserId UUID userId, @CurrentSessionId UUID currentSessionId, @PathVariable UUID id) {
		this.sessions.close(userId, id, currentSessionId);
	}

	record SessionResponse(UUID id, String device, Instant createdAt, boolean current) {
	}

}
