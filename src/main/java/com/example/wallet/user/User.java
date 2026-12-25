package com.example.wallet.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "users")
public class User {

	public static final String PH_MOBILE_NUMBER = "\\+639\\d{9}";

	static final int MIN_PASSWORD_LENGTH = 12;

	static final int MAX_PASSWORD_LENGTH = 64;

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private String mobileNumber;

	private String fullName;

	private String passwordHash;

	@Enumerated(EnumType.STRING)
	private Role role;

	private Instant createdAt;

	protected User() {
	}

	User(String mobileNumber, String fullName, String passwordHash, Role role) {
		this.mobileNumber = mobileNumber;
		this.fullName = fullName;
		this.passwordHash = passwordHash;
		this.role = role;
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	public UUID getId() {
		return this.id;
	}

	public String getMobileNumber() {
		return this.mobileNumber;
	}

	public String getFullName() {
		return this.fullName;
	}

	/** What other people see: enough to recognize someone you know, for example "An••• R.". */
	public String maskedName() {
		String[] words = this.fullName.strip().split("\\s+");
		int firstLength = words[0].codePointCount(0, words[0].length());
		String masked = firstCharacters(words[0], Math.clamp(firstLength - 1, 0, 2)) + "•••";
		if (words.length == 1) {
			return masked;
		}
		return masked + " " + firstCharacters(words[words.length - 1], 1) + ".";
	}

	private static String firstCharacters(String word, int count) {
		return word.substring(0, word.offsetByCodePoints(0, count));
	}

	String getPasswordHash() {
		return this.passwordHash;
	}

	void setPasswordHash(String passwordHash) {
		this.passwordHash = passwordHash;
	}

	public Role getRole() {
		return this.role;
	}

}
