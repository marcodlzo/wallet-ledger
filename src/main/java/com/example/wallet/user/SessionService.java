package com.example.wallet.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SessionService {

	private static final Log logger = LogFactory.getLog(SessionService.class);

	private final SessionRepository sessions;

	SessionService(SessionRepository sessions) {
		this.sessions = sessions;
	}

	@Transactional(readOnly = true)
	public List<Session> listOpen(UUID userId) {
		return this.sessions.findByUserIdAndExpiresAtAfterOrderByCreatedAtDesc(userId, Instant.now());
	}

	/** Expired sessions are already useless. This only stops the table from growing forever. */
	@Scheduled(cron = "0 0 3 * * *", zone = "Asia/Manila")
	@Transactional
	public void deleteExpired() {
		int deleted = this.sessions.deleteExpiredBefore(Instant.now().minus(1, ChronoUnit.DAYS));
		logger.info("Deleted " + deleted + " expired sessions");
	}

	/** Closing a session that is already closed is fine: the result is the same. */
	@Transactional
	public void close(UUID userId, UUID sessionId) {
		this.sessions.deleteOwnedBy(userId, sessionId);
	}

}
