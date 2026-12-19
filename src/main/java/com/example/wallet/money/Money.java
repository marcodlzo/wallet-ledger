package com.example.wallet.money;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * An amount in Philippine pesos, held as whole centavos. Never uses floating point.
 * Arithmetic throws {@link ArithmeticException} instead of silently overflowing.
 */
public record Money(long centavos) {

	private static final int DECIMALS = 2;

	public static Money ofPesos(BigDecimal pesos) {
		if (pesos.stripTrailingZeros().scale() > DECIMALS) {
			throw new IllegalArgumentException("Amount must have at most two decimal places");
		}
		try {
			return new Money(pesos.movePointRight(DECIMALS).longValueExact());
		}
		catch (ArithmeticException ex) {
			throw new IllegalArgumentException("Amount is too large", ex);
		}
	}

	public Money plus(Money other) {
		return new Money(Math.addExact(this.centavos, other.centavos));
	}

	public Money negated() {
		return new Money(Math.negateExact(this.centavos));
	}

	/** Written to JSON as a string, so clients do not parse it as a floating-point number. */
	@JsonValue
	@Override
	public String toString() {
		return BigDecimal.valueOf(this.centavos, DECIMALS).toPlainString();
	}

}
