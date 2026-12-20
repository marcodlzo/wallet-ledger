package com.example.wallet.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

	private final UserRepository users;

	private final PasswordEncoder passwordEncoder;

	UserService(UserRepository users, PasswordEncoder passwordEncoder) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
	}

	/** Public registration always creates a plain user, whatever the request contains. */
	public User register(String mobileNumber, String fullName, String password) {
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

	User get(UUID userId) {
		return this.users.findById(userId).orElseThrow();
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
