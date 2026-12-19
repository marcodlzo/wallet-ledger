package com.example.wallet.user;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SessionService {

	private final SessionRepository sessions;

	SessionService(SessionRepository sessions) {
		this.sessions = sessions;
	}

	/** Closing a session that is already closed is fine: the result is the same. */
	@Transactional
	public void close(UUID userId, UUID sessionId) {
		this.sessions.deleteOwnedBy(userId, sessionId);
	}

}
