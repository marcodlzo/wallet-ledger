package com.example.wallet.user;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shows users who got into their account, and who tried to. */
@Service
class LoginActivityService {

	private static final Limit LATEST = Limit.of(10);

	private final LoginAttemptRepository attempts;

	LoginActivityService(LoginAttemptRepository attempts) {
		this.attempts = attempts;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void recordLogin(LoginAttempt attempt) {
		this.attempts.save(attempt);
	}

	/**
	 * Runs in the background. There is nothing to record for an unknown number, so an answer that
	 * waited for this would take longer for the numbers that exist.
	 */
	@Async
	@Transactional
	public void recordWrongPassword(LoginAttempt attempt) {
		this.attempts.save(attempt);
	}

	/** The newest of each kind, so that many wrong passwords can't push a login off the list. */
	@Transactional(readOnly = true)
	public List<LoginAttempt> listRecent(UUID userId) {
		return Stream.of(true, false)
			.flatMap((successful) -> this.attempts
				.findByUserIdAndSuccessfulOrderByAttemptedAtDesc(userId, successful, LATEST)
				.stream())
			.sorted(Comparator.comparing(LoginAttempt::getAttemptedAt).reversed())
			.toList();
	}

}
