package com.example.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.wallet.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvTest {

	@Test
	void quotesOnlyTheCellsThatNeedIt() {
		assertThat(Csv.line("plain", "a,b", "say \"hi\"", "two\nlines", null))
			.isEqualTo("plain,\"a,b\",\"say \"\"hi\"\"\",\"two\nlines\",\r\n");
	}

	/** Spreadsheets also run a formula if spaces or quotes come first in the file. */
	@ParameterizedTest
	@ValueSource(strings = { "=1+1", "+1", "-1", "@SUM(A1)", "\t=1", "\r=1", " =1" })
	void marksTextThatASpreadsheetWouldRun(String text) {
		assertThat(Csv.line(text)).startsWith((text.contains("\r")) ? "\"'" : "'");
	}

	@Test
	void keepsANegativeAmountAsANumber() {
		assertThat(Csv.line(new Money(-12_075))).isEqualTo("-120.75\r\n");
	}

}
