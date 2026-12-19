package com.example.wallet.user;

import java.util.UUID;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Runs for every request with a token, after the signature and expiry checks. It costs one
 * primary key lookup, and in return a logout takes effect at once.
 */
@Component
class SessionValidator implements OAuth2TokenValidator<Jwt> {

	private static final OAuth2Error CLOSED = new OAuth2Error("invalid_token", "The session is closed", null);

	private final SessionRepository sessions;

	SessionValidator(SessionRepository sessions) {
		this.sessions = sessions;
	}

	@Override
	public OAuth2TokenValidatorResult validate(Jwt token) {
		boolean open = token.getId() != null && this.sessions.existsById(UUID.fromString(token.getId()));
		return open ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(CLOSED);
	}

}
