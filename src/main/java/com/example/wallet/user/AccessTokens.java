package com.example.wallet.user;

import java.time.Instant;
import java.util.List;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/** Issues the signed tokens that clients send with every request. */
@Component
class AccessTokens {

	private final JwtEncoder encoder;

	AccessTokens(JwtEncoder encoder) {
		this.encoder = encoder;
	}

	AccessToken issueTo(User user, Session session) {
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.id(session.getId().toString())
			.subject(user.getId().toString())
			.issuedAt(session.getCreatedAt())
			.expiresAt(session.getExpiresAt())
			.claim("roles", List.of(user.getRole().name()))
			.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return new AccessToken(this.encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(),
				session.getExpiresAt());
	}

	record AccessToken(String accessToken, Instant expiresAt) {
	}

}
