package com.example.wallet.user;

import java.time.Instant;
import java.util.List;

import com.example.wallet.security.JwtProperties;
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

	private final JwtProperties properties;

	AccessTokens(JwtEncoder encoder, JwtProperties properties) {
		this.encoder = encoder;
		this.properties = properties;
	}

	AccessToken issueTo(User user) {
		Instant now = Instant.now();
		Instant expiresAt = now.plus(this.properties.lifetime());
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(user.getId().toString())
			.issuedAt(now)
			.expiresAt(expiresAt)
			.claim("roles", List.of(user.getRole().name()))
			.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return new AccessToken(this.encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(),
				expiresAt);
	}

	record AccessToken(String accessToken, Instant expiresAt) {
	}

}
