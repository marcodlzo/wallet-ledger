package com.example.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.wallet.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

	/** A spreadsheet that separates cells with semicolons starts a new cell there, even inside quotes. */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`',
			textBlock = """
					x;=1+1        | x;'=1+1
					x; @SUM(A1)   | x;' @SUM(A1)
					x;-1;+1       | x;'-1;'+1
					=1;=2         | '=1;'=2
					;;=1          | ;;'=1
					x;"=1+1";y    | "x;'""=1+1"";y"
					""")
	void marksAFormulaAfterASemicolon(String text, String cell) {
		assertThat(Csv.line(text)).isEqualTo(cell + "\r\n");
	}

	@ParameterizedTest
	@ValueSource(strings = { "a;b", "a;b=1", "a-b; c", "a;", "1+1=2" })
	void keepsTextWithoutAFormula(String text) {
		assertThat(Csv.line(text)).isEqualTo(text + "\r\n");
	}

	@Test
	void keepsANegativeAmountAsANumber() {
		assertThat(Csv.line(new Money(-12_075))).isEqualTo("-120.75\r\n");
	}

}
