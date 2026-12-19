package com.example.wallet.security;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param secret Base64 of at least 32 random bytes. If absent, a random key is used and
 * all tokens stop working when the application restarts.
 * @param lifetime how long a token is valid after login
 */
@ConfigurationProperties("wallet.jwt")
public record JwtProperties(String secret, @DefaultValue("30m") Duration lifetime) {

}
