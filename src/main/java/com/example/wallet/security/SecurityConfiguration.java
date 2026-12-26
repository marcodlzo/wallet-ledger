package com.example.wallet.security;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.DispatcherType;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ JwtProperties.class, MetricsProperties.class })
class SecurityConfiguration {

	private static final Log logger = LogFactory.getLog(SecurityConfiguration.class);

	private static final int KEY_BYTES = 32;

	/** The page loads only its own files. An injected script could not run or send data away. */
	private static final String CONTENT_SECURITY_POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; "
			+ "font-src 'self'; img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; "
			+ "frame-ancestors 'none'";

	/** Swagger UI needs inline styles. Only the documentation allows them, not the page that shows money. */
	private static final String DOCUMENTATION_SECURITY_POLICY = CONTENT_SECURITY_POLICY
		.replace("style-src 'self'", "style-src 'self' 'unsafe-inline'")
		.replace("img-src 'self'", "img-src 'self' data:");

	@Bean
	@Order(1)
	SecurityFilterChain documentation(HttpSecurity http) throws Exception {
		return http.securityMatcher("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**")
			.csrf((csrf) -> csrf.disable())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.headers((headers) -> headers
				.contentSecurityPolicy((policy) -> policy.policyDirectives(DOCUMENTATION_SECURITY_POLICY)))
			.authorizeHttpRequests((requests) -> requests.anyRequest().permitAll())
			.build();
	}

	/**
	 * Covers all of the actuator, not only the metrics. Otherwise the rules of the API would
	 * apply to whatever is exposed later, and every customer who is logged in could read it.
	 */
	@Bean
	@Order(2)
	SecurityFilterChain monitoring(HttpSecurity http, MetricsProperties metrics) throws Exception {
		return http.securityMatcher("/actuator/**")
			.csrf((csrf) -> csrf.disable())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.headers((headers) -> headers
				.contentSecurityPolicy((policy) -> policy.policyDirectives(CONTENT_SECURITY_POLICY)))
			.authorizeHttpRequests((requests) -> requests
				.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
						"/actuator/health/readiness")
				.permitAll()
				.anyRequest()
				.authenticated())
			.oauth2ResourceServer(
					(server) -> server.opaqueToken((token) -> token.introspector(new MetricsToken(metrics.token()))))
			.build();
	}

	@Bean
	SecurityFilterChain api(HttpSecurity http) throws Exception {
		return http
			// Safe to disable: the API reads a bearer token, never a cookie.
			.csrf((csrf) -> csrf.disable())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.headers((headers) -> headers
				.contentSecurityPolicy((policy) -> policy.policyDirectives(CONTENT_SECURITY_POLICY)))
			.authorizeHttpRequests((requests) -> requests
				// Lets error responses through, so a server error is not reported as 401.
				.dispatcherTypeMatchers(DispatcherType.ERROR)
				.permitAll()
				.requestMatchers(HttpMethod.POST, "/api/users", "/api/login")
				.permitAll()
				.requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**")
				.permitAll()
				.requestMatchers("/api/cash-ins/**", "/api/cash-outs/**", "/api/counter/**")
				.hasRole("AGENT")
				.anyRequest()
				.authenticated())
			.oauth2ResourceServer(
					(server) -> server.jwt((jwt) -> jwt.jwtAuthenticationConverter(rolesFromToken())))
			.build();
	}

	private static JwtAuthenticationConverter rolesFromToken() {
		JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
		authorities.setAuthoritiesClaimName("roles");
		authorities.setAuthorityPrefix("ROLE_");
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(authorities);
		return converter;
	}

	@Bean
	SecretKey jwtKey(JwtProperties properties) {
		return new SecretKeySpec(keyBytes(properties.secret()), "HmacSHA256");
	}

	private static byte[] keyBytes(String secret) {
		if (secret == null || secret.isBlank()) {
			logger.warn("wallet.jwt.secret is not set. Using a random key: tokens will not survive a restart.");
			byte[] random = new byte[KEY_BYTES];
			new SecureRandom().nextBytes(random);
			return random;
		}
		byte[] decoded = Base64.getDecoder().decode(secret);
		if (decoded.length < KEY_BYTES) {
			throw new IllegalStateException("wallet.jwt.secret must be Base64 of at least 32 bytes");
		}
		return decoded;
	}

	@Bean
	JwtEncoder jwtEncoder(SecretKey jwtKey) {
		return NimbusJwtEncoder.withSecretKey(jwtKey).build();
	}

	@Bean
	JwtDecoder jwtDecoder(SecretKey jwtKey, OAuth2TokenValidator<Jwt> sessionValidator) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtKey).build();
		// By default, a token works for a minute longer, for servers whose clocks differ. This application
		// issues its own tokens, and they never say that they only start to work later.
		JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ZERO);
		decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(expiry, sessionValidator));
		return decoder;
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
	}

}
