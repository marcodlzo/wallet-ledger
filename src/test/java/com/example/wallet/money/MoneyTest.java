package com.example.wallet.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class MoneyTest {

	@Test
	void convertsPesosToCentavos() {
		assertThat(Money.ofPesos(new BigDecimal("100.50")).centavos()).isEqualTo(10_050);
	}

	@Test
	void acceptsTrailingZerosBeyondTwoDecimals() {
		assertThat(Money.ofPesos(new BigDecimal("1.5000")).centavos()).isEqualTo(150);
	}

	@Test
	void rejectsFractionsOfACentavo() {
		assertThatThrownBy(() -> Money.ofPesos(new BigDecimal("0.001")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("two decimal places");
	}

	@Test
	void rejectsAmountsTooLargeToStore() {
		assertThatThrownBy(() -> Money.ofPesos(new BigDecimal("1e30")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("too large");
	}

	@Test
	void formatsWithExactlyTwoDecimals() {
		assertThat(new Money(5).toString()).isEqualTo("0.05");
		assertThat(new Money(-10_050).toString()).isEqualTo("-100.50");
	}

}
