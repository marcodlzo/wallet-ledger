package com.example.wallet.user;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.wallet.ratelimit.RateLimiter;
import com.example.wallet.security.JwtProperties;
import com.example.wallet.user.AccessTokens.AccessToken;
import com.example.wallet.user.KnownDeviceService.Device;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checks passwords. Hashing is slow on purpose, so it happens outside database
 * transactions, and does not keep a connection busy.
 */
@Service
class LoginService {

	private static final int PASSWORD_ATTEMPTS = 5;

	private static final Duration PASSWORD_WINDOW = Duration.ofMinutes(15);

	private static final int MAX_BROWSER_LENGTH = 200;

	private final UserRepository users;

	private final SessionRepository sessions;

	private final KnownDeviceService devices;

	private final LoginActivityService activity;

	private final PasswordEncoder passwordEncoder;

	private final AccessTokens tokens;

	private final RateLimiter limiter;

	private final TransactionTemplate transaction;

	private final ApplicationEventPublisher events;

	private final Duration sessionLifetime;

	private final String hashForUnknownUsers;

	LoginService(UserRepository users, SessionRepository sessions, KnownDeviceService devices,
			LoginActivityService activity, PasswordEncoder passwordEncoder, AccessTokens tokens,
			RateLimiter limiter, TransactionTemplate transaction, ApplicationEventPublisher events,
			JwtProperties properties) {
		this.users = users;
		this.sessions = sessions;
		this.devices = devices;
		this.activity = activity;
		this.passwordEncoder = passwordEncoder;
		this.tokens = tokens;
		this.limiter = limiter;
		this.transaction = transaction;
		this.events = events;
		this.sessionLifetime = properties.lifetime();
		this.hashForUnknownUsers = passwordEncoder.encode(UUID.randomUUID().toString());
	}

	/**
	 * The limit counts unknown numbers too, so it does not reveal which numbers exist. All devices
	 * that never logged in share the attempts for a number. Each known device has its own, so
	 * someone who uses up the shared ones does not lock the owner out of their own phone.
	 *
	 * @param deviceTokens what earlier logins on this device returned, for this user or for others
	 */
	NewLogin login(String mobileNumber, String password, String userAgent, List<String> deviceTokens) {
		String browser = userAgent.substring(0, Math.min(userAgent.length(), MAX_BROWSER_LENGTH));
		Optional<Device> device = this.devices.find(mobileNumber, deviceTokens);
		String attemptKey = device.map((known) -> "login-device:" + known.id()).orElse("login:" + mobileNumber);
		this.limiter.attempt(attemptKey, PASSWORD_ATTEMPTS, PASSWORD_WINDOW);
		Optional<User> user = this.users.findByMobileNumber(mobileNumber);
		// Always check a hash, so response time does not reveal which numbers exist.
		String hash = user.map(User::getPasswordHash).orElse(this.hashForUnknownUsers);
		boolean passwordMatches = this.passwordEncoder.matches(password, hash);
		if (user.isEmpty() || !passwordMatches) {
			user.map((owner) -> new LoginAttempt(owner.getId(), false, browser, device.isPresent()))
				.ifPresent(this.activity::recordWrongPassword);
			throw new InvalidLoginException();
		}
		// Only its own attempts. Otherwise every login of the owner would give strangers new guesses.
		this.limiter.reset(attemptKey);
		return this.transaction.execute((status) -> open(user.get(), device, browser));
	}

	private NewLogin open(User user, Optional<Device> knownDevice, String browser) {
		// Otherwise a login with a stolen password could finish just after the owner changed it, and stay.
		this.users.lockIfPasswordIsStill(user.getId(), user.getPasswordHash()).orElseThrow(InvalidLoginException::new);
		Device device = knownDevice.filter(this.devices::use).orElseGet(() -> this.devices.add(user.getId()));
		Session session = this.sessions.save(new Session(user.getId(), device.id(), browser, this.sessionLifetime));
		this.activity.recordLogin(new LoginAttempt(user.getId(), true, browser, knownDevice.isPresent()));
		AccessToken token = this.tokens.issueTo(user, session);
		return new NewLogin(token.accessToken(), token.expiresAt(), device.token());
	}

	/** Also logs out and forgets every other device, in case the old password was stolen. */
	void changePassword(UUID userId, UUID sessionId, String currentPassword, String newPassword) {
		User user = this.users.findById(userId).orElseThrow();
		// Before the attempt is counted, because this says nothing about the current password.
		WeakPasswords.refuse(newPassword, user.getMobileNumber());
		String attemptKey = "password:" + userId;
		this.limiter.attempt(attemptKey, PASSWORD_ATTEMPTS, PASSWORD_WINDOW);
		if (!this.passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
			throw new WrongPasswordException();
		}
		this.limiter.reset(attemptKey);
		String newHash = this.passwordEncoder.encode(newPassword);
		this.transaction.executeWithoutResult((status) -> {
			this.users.lockIfPasswordIsStill(userId, user.getPasswordHash()).orElseThrow(WrongPasswordException::new);
			user.setPasswordHash(newHash);
			this.users.save(user);
			this.devices.forgetOthers(userId, sessionId);
			this.sessions.deleteOthers(userId, sessionId);
			this.events.publishEvent(new LoginsRevoked(userId));
		});
	}

	/** @param deviceToken to send with later logins on the same device */
	record NewLogin(String accessToken, Instant expiresAt, String deviceToken) {
	}

}
