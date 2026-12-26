package com.example.wallet.user;

import java.util.Optional;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

	private static final Log logger = LogFactory.getLog(UserService.class);

	private final UserRepository users;

	private final SessionRepository sessions;

	private final PasswordEncoder passwordEncoder;

	UserService(UserRepository users, SessionRepository sessions, PasswordEncoder passwordEncoder) {
		this.users = users;
		this.sessions = sessions;
		this.passwordEncoder = passwordEncoder;
	}

	/** Public registration always creates a plain user, whatever the request contains. */
	public User register(String mobileNumber, String fullName, String password) {
		WeakPasswords.refuse(password, mobileNumber);
		return create(mobileNumber, fullName, password, Role.USER);
	}

	public Optional<User> findByMobileNumber(String mobileNumber) {
		return this.users.findByMobileNumber(mobileNumber);
	}

	/** Makes everything that calls this for the same user queue, until the transaction of the caller ends. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lock(UUID userId) {
		this.users.lock(userId);
	}

	/**
	 * Like {@link #lock}, for what must not outlive the login it came from. The token was checked before
	 * the wait for the lock, and the user may have ended the login meanwhile.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockWhileLoggedIn(UUID userId, UUID sessionId) {
		this.users.lock(userId);
		if (!this.sessions.existsById(sessionId)) {
			throw new LoginEndedException();
		}
	}

	public User get(UUID userId) {
		return this.users.findById(userId).orElseThrow();
	}

	/**
	 * Never changes the password of an existing agent, who may have chosen a new one through the API.
	 * @param password only needed to create the agent, so it can be missing afterwards
	 */
	void ensureAgentExists(String mobileNumber, String password) {
		Optional<User> existing = this.users.findByMobileNumber(mobileNumber);
		if (existing.isPresent()) {
			checkExistingAgent(existing.get(), password);
			return;
		}
		checkAgentPassword(password, mobileNumber);
		try {
			create(mobileNumber, "Cash-in agent", password, Role.AGENT);
		}
		catch (MobileNumberTakenException ex) {
			// Another server that started at the same time was faster.
			checkExistingAgent(this.users.findByMobileNumber(mobileNumber).orElseThrow(() -> ex), password);
		}
	}

	private void checkExistingAgent(User existing, String password) {
		if (existing.getRole() != Role.AGENT) {
			throw new IllegalStateException("The configured agent mobile number belongs to a normal user");
		}
		if (password != null && !password.isBlank()
				&& !this.passwordEncoder.matches(password, existing.getPasswordHash())) {
			logger.warn("wallet.agent.password is not the current password of the agent. It was not changed.");
		}
	}

	/** The same rules as for a registration. The message leaves out the password, because logs are not secret. */
	private static void checkAgentPassword(String password, String mobileNumber) {
		int length = (password != null) ? password.length() : 0;
		if (length < User.MIN_PASSWORD_LENGTH || length > User.MAX_PASSWORD_LENGTH) {
			throw new IllegalStateException("wallet.agent.password must have %d to %d characters"
				.formatted(User.MIN_PASSWORD_LENGTH, User.MAX_PASSWORD_LENGTH));
		}
		try {
			WeakPasswords.refuse(password, mobileNumber);
		}
		catch (WeakPasswordException ex) {
			throw new IllegalStateException("wallet.agent.password was refused. " + ex.getMessage(), ex);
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
