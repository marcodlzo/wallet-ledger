package com.example.wallet.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UserTest {

	@ParameterizedTest
	@CsvSource({ "'', •••", "Ana Reyes, An••• R.", "Juan Miguel Dela Cruz, Ju••• C.", "Ben, Be•••", "Jo Uy, J••• U.", "X, •••",
			"Ñino  Peña, Ñi••• P." })
	void masksTheNameShownToOtherPeople(String fullName, String masked) {
		User user = new User("+639171234567", fullName, "hash", Role.USER);

		assertThat(user.maskedName()).isEqualTo(masked);
	}

}
