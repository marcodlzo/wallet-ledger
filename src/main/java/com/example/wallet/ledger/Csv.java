package com.example.wallet.ledger;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Writes lines of a CSV file (RFC 4180) that is safe to open in a spreadsheet. */
final class Csv {

	/** Excel needs this at the start of the file to read it as UTF-8. */
	static final String BYTE_ORDER_MARK = "\uFEFF";

	/**
	 * The places in a text where a spreadsheet would find a formula. In countries with a decimal
	 * comma, it separates cells with semicolons, and then ignores quotes in the middle of a cell.
	 */
	private static final Pattern FORMULA_START = Pattern.compile("^(?=\\s*[=+\\-@])|(?<=;)(?=[\\s\"]*[=+\\-@])");

	private static final Pattern NEEDS_QUOTES = Pattern.compile(".*[\",\r\n].*", Pattern.DOTALL);

	private Csv() {
	}

	static String line(Object... cells) {
		return Arrays.stream(cells).map(Csv::cell).collect(Collectors.joining(",", "", "\r\n"));
	}

	/**
	 * Only text is checked for formulas. A sender chooses the note that the other person
	 * downloads, and a spreadsheet would run a note such as "=HYPERLINK(...)".
	 */
	private static String cell(Object value) {
		if (value == null) {
			return "";
		}
		String text = value.toString();
		if (value instanceof String) {
			text = FORMULA_START.matcher(text).replaceAll("'");
		}
		return NEEDS_QUOTES.matcher(text).matches() ? '"' + text.replace("\"", "\"\"") + '"' : text;
	}

}
