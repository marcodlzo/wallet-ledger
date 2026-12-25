package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Text needs a contrast of 4.5 to be readable for people with weak eyesight (WCAG 2.2, level AA). */
class ColorContrastTest {

	private static final Pattern COLOR = Pattern.compile("--([a-z-]+): (#[0-9a-f]{6}|var\\(--([a-z-]+)\\));");

	@ParameterizedTest
	@CsvSource({ "ink, paper", "ink, table-top", "ink, field", "ink, hover", "ink, alert", "ink, success",
			"ink, paper-line", "ink-soft, paper", "ink-soft, field", "money-in, paper", "stamp, paper",
			"placeholder, field", "on-primary, primary", "on-primary, primary-hover", "foil, cloth" })
	void textIsReadableInBothThemes(String text, String background) throws IOException {
		assertThat(contrast(colors("light"), text, background)).as("light").isGreaterThanOrEqualTo(4.5);
		assertThat(contrast(colors("dark"), text, background)).as("dark").isGreaterThanOrEqualTo(4.5);
	}

	/** People who use a keyboard need to see where they are. A line needs less contrast than text. */
	@ParameterizedTest
	@ValueSource(strings = { "paper", "field" })
	void theFocusRingIsVisibleInBothThemes(String background) throws IOException {
		assertThat(contrast(colors("light"), "focus", background)).as("light").isGreaterThanOrEqualTo(3);
		assertThat(contrast(colors("dark"), "focus", background)).as("dark").isGreaterThanOrEqualTo(3);
	}

	/** Phones paint the bar around the page in this color. */
	@ParameterizedTest
	@ValueSource(strings = { "light", "dark" })
	void theBrowserBarHasTheColorOfThePaper(String theme) throws IOException {
		assertThat(Files.readString(Path.of("src/main/resources/static/index.html")))
			.contains("<meta name=\"theme-color\" content=\"%s\" media=\"(prefers-color-scheme: %s)\">"
				.formatted(colors(theme).get("paper"), theme));
	}

	private static Map<String, String> colors(String theme) throws IOException {
		String css = Files.readString(Path.of("src/main/resources/static/assets/app.css"));
		int dark = css.indexOf("@media (prefers-color-scheme: dark)");
		assertThat(dark).as("start of the dark theme").isPositive();
		Map<String, String> colors = new HashMap<>();
		read(css.substring(0, dark), colors);
		if (theme.equals("dark")) {
			read(css.substring(dark), colors);
		}
		return colors;
	}

	private static void read(String css, Map<String, String> colors) {
		Matcher matcher = COLOR.matcher(css);
		while (matcher.find()) {
			colors.put(matcher.group(1), (matcher.group(3) != null) ? matcher.group(3) : matcher.group(2));
		}
	}

	private static double contrast(Map<String, String> colors, String one, String other) {
		double first = luminance(colors, one) + 0.05;
		double second = luminance(colors, other) + 0.05;
		return Math.max(first, second) / Math.min(first, second);
	}

	private static double luminance(Map<String, String> colors, String name) {
		String value = colors.get(name);
		assertThat(value).as(name).isNotNull();
		if (!value.startsWith("#")) {
			return luminance(colors, value);
		}
		int rgb = Integer.parseInt(value.substring(1), 16);
		return 0.2126 * linear(rgb >> 16 & 0xFF) + 0.7152 * linear(rgb >> 8 & 0xFF) + 0.0722 * linear(rgb & 0xFF);
	}

	private static double linear(int channel) {
		double share = channel / 255.0;
		return (share <= 0.04045) ? share / 12.92 : Math.pow((share + 0.055) / 1.055, 2.4);
	}

}
