package com.example.wallet.user;

import java.util.Locale;
import java.util.Set;

/**
 * Finds passwords that a stranger would try first. Only new passwords are checked, never a
 * login, so nobody is locked out by a rule that is newer than their password.
 */
final class WeakPasswords {

	private static final int PREFIX_LENGTH = "+639".length();

	/** Often used passwords that are long enough to be accepted otherwise, in lower case. */
	private static final Set<String> COMMON = Set.of("000000000000", "111111111111", "111111222222", "112233445566",
			"121212121212", "123123123123", "123412341234", "123456123456", "123456654321", "123456789000",
			"123456789012", "1234567890123", "12345678901234", "123456789012345", "1234567890123456", "123456789123",
			"123456789123456789", "123456789abc", "1234567891011", "123456qwerty", "123qweasdzxc", "147258369000",
			"1q2w3e4r5t6y", "1q2w3e4r5t6y7u8i9o0p", "1qaz2wsx3edc", "1qaz2wsx3edc4rfv", "987654321000",
			"999999999999", "abc123456789", "abcd12345678", "abcdefghijkl", "abcdefghijklmnopqrstuvwxyz",
			"abcdefg12345", "adminadmin123", "administrator", "administrator1", "adminpassword", "asdfghjkl123",
			"asdfghjkl1234", "asdfghjklqwertyuiop", "changemenow1", "iloveyou1234", "iloveyou12345",
			"iloveyou123456", "iloveyouforever", "iloveyousomuch", "letmein12345", "letmein123456", "mahalkita123",
			"mahalkita1234", "mypassword123", "p@ssw0rd1234", "p@ssword1234", "passw0rd1234", "password1234",
			"password1234!", "password12345", "password123456", "password123456789", "password123!",
			"passwordpassword", "philippines1", "philippines123", "pilipinas123", "q1w2e3r4t5y6", "qazwsxedcrfv",
			"qwerty123456", "qwerty1234567", "qwerty123456789", "qwertyqwerty", "qwertyuiop12", "qwertyuiop123",
			"qwertyuiop1234567890", "qwertyuiopasdfghjkl", "qwertyuiopasdfghjklzxcvbnm", "sunshine1234",
			"thisismypassword", "welcome12345", "zxcvbnm12345", "zxcvbnm123456", "zaq12wsxcde3");

	private WeakPasswords() {
	}

	static void refuse(String password, String mobileNumber) {
		// Without the prefix, which can be written as +63, 63 or 0. Spaces and hyphens do not hide the number.
		String digits = password.replaceAll("\\D", "");
		if (digits.contains(mobileNumber.substring(PREFIX_LENGTH))
				|| COMMON.contains(password.toLowerCase(Locale.ROOT))) {
			throw new WeakPasswordException();
		}
	}

}
