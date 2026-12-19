package com.example.wallet.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.example.wallet.IntegrationTest;
import com.example.wallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@IntegrationTest
class AccessTokenTest {

	@Autowired
	WalletApi wallet;

	@Autowired
	JwtEncoder applicationEncoder;

	@Test
	void requiresAToken() {
		assertThat(this.wallet.getWithToken(null, "/api/accounts")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void acceptsAValidToken() {
		String token = token(this.applicationEncoder, Instant.now().plusSeconds(300));

		assertThat(this.wallet.getWithToken(token, "/api/accounts")).hasStatusOk();
	}

	@Test
	void rejectsATokenSignedWithAnotherKey() {
		SecretKey attackerKey = new SecretKeySpec(new byte[32], "HmacSHA256");
		JwtEncoder attackerEncoder = NimbusJwtEncoder.withSecretKey(attackerKey).build();

		String token = token(attackerEncoder, Instant.now().plusSeconds(300));

		assertThat(this.wallet.getWithToken(token, "/api/accounts")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void rejectsAnExpiredToken() {
		String token = token(this.applicationEncoder, Instant.now().minusSeconds(300));

		assertThat(this.wallet.getWithToken(token, "/api/accounts")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	private static String token(JwtEncoder encoder, Instant expiresAt) {
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(UUID.randomUUID().toString())
			.issuedAt(expiresAt.minusSeconds(600))
			.expiresAt(expiresAt)
			.claim("roles", List.of("USER"))
			.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

}
