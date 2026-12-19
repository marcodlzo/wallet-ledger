package com.example.wallet.user;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import com.example.wallet.ratelimit.RateLimiter;
import com.example.wallet.security.JwtProperties;
import com.example.wallet.user.AccessTokens.AccessToken;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

	private static final int PASSWORD_ATTEMPTS = 5;

	private static final Duration PASSWORD_WINDOW = Duration.ofMinutes(15);

	private final UserRepository users;

	private final PasswordEncoder passwordEncoder;

	private final AccessTokens tokens;

	private final SessionRepository sessions;

	private final Duration sessionLifetime;

	private final RateLimiter limiter;

	private final String hashForUnknownUsers;

	UserService(UserRepository users, PasswordEncoder passwordEncoder, AccessTokens tokens,
			SessionRepository sessions, JwtProperties properties, RateLimiter limiter) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.tokens = tokens;
		this.sessions = sessions;
		this.sessionLifetime = properties.lifetime();
		this.limiter = limiter;
		this.hashForUnknownUsers = passwordEncoder.encode(UUID.randomUUID().toString());
	}

	/** Public registration always creates a plain user, whatever the request contains. */
	public User register(String mobileNumber, String fullName, String password) {
		return create(mobileNumber, fullName, password, Role.USER);
	}

	public Optional<User> findByMobileNumber(String mobileNumber) {
		return this.users.findByMobileNumber(mobileNumber);
	}

	User get(UUID userId) {
		return this.users.findById(userId).orElseThrow();
	}

	/**
	 * The limit counts unknown numbers too, so it does not reveal which numbers exist. Someone
	 * can lock a number for 15 minutes on purpose, but its open sessions keep working.
	 */
	AccessToken login(String mobileNumber, String password, String device) {
		String attemptKey = "login:" + mobileNumber;
		this.limiter.attempt(attemptKey, PASSWORD_ATTEMPTS, PASSWORD_WINDOW);
		Optional<User> user = this.users.findByMobileNumber(mobileNumber);
		// Always check a hash, so response time does not reveal which numbers exist.
		String hash = user.map(User::getPasswordHash).orElse(this.hashForUnknownUsers);
		boolean passwordMatches = this.passwordEncoder.matches(password, hash);
		if (user.isEmpty() || !passwordMatches) {
			throw new InvalidLoginException();
		}
		this.limiter.reset(attemptKey);
		return openSession(user.get(), device);
	}

	/** Also logs out every other device, in case the old password was stolen. */
	@Transactional
	void changePassword(UUID userId, UUID sessionId, String currentPassword, String newPassword) {
		String attemptKey = "password:" + userId;
		this.limiter.attempt(attemptKey, PASSWORD_ATTEMPTS, PASSWORD_WINDOW);
		User user = get(userId);
		if (!this.passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
			throw new WrongPasswordException();
		}
		user.setPasswordHash(this.passwordEncoder.encode(newPassword));
		this.users.saveAndFlush(user);
		this.sessions.deleteOthers(userId, sessionId);
		this.limiter.reset(attemptKey);
	}

	private AccessToken openSession(User user, String device) {
		Session session = this.sessions.save(new Session(user.getId(), device, this.sessionLifetime));
		return this.tokens.issueTo(user, session);
	}

	void ensureAgentExists(String mobileNumber, String password) {
		Optional<User> existing = this.users.findByMobileNumber(mobileNumber);
		if (existing.isEmpty()) {
			create(mobileNumber, "Cash-in agent", password, Role.AGENT);
		}
		else if (existing.get().getRole() != Role.AGENT) {
			throw new IllegalStateException("The configured agent mobile number belongs to a normal user");
		}
	}

	private User create(String mobileNumber, String fullName, String password, Role role) {
		User user = new User(mobileNumber, fullName.strip(), this.passwordEncoder.encode(password), role);
		try {
			return this.users.saveAndFlush(user);
		}
		catch (DataIntegrityViolationException ex) {
			throw new MobileNumberTakenException(ex);
		}
	}

}
