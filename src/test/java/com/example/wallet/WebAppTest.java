package com.example.wallet;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Dialog;
import com.microsoft.playwright.Download;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.ForcedColors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Uses the web page like a person would, in the Chrome that is installed on this computer.
 * To use Edge instead, run with {@code -Dbrowser=msedge}.
 */
@Tag("browser")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "wallet.agent.mobile-number=" + WalletApi.AGENT_MOBILE_NUMBER,
				"wallet.agent.password=" + WalletApi.AGENT_PASSWORD })
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, WalletApi.class })
class WebAppTest {

	private static final String PAYMENTS = "**/api/transfers";

	private static final String REQUESTS = "**/api/money-requests";

	private static final String TAKEN_BACK_LATER = "Cash-ins taken back later count on the day they were taken back.";

	private static final String OLDER_AT_COUNTER = "**/api/counter/entries?before=*";

	/** For what the page only finds out by asking the server every few seconds. */
	private static final LocatorAssertions.IsVisibleOptions SOON = new LocatorAssertions.IsVisibleOptions()
		.setTimeout(15_000);

	private static Playwright playwright;

	private static Browser browser;

	@LocalServerPort
	int port;

	/** Prepares data quickly, so each test clicks only through the part it is about. */
	@Autowired
	WalletApi wallet;

	@Autowired
	JdbcClient jdbc;

	private final List<String> scriptErrors = new ArrayList<>();

	private BrowserContext context;

	private Page page;

	@BeforeAll
	static void startBrowser() {
		playwright = Playwright
			.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
		browser = playwright.chromium()
			.launch(new BrowserType.LaunchOptions().setChannel(System.getProperty("browser", "chrome")));
	}

	@AfterAll
	static void stopBrowser() {
		playwright.close();
	}

	@BeforeEach
	void openPage() {
		this.context = browser.newContext(new Browser.NewContextOptions().setBaseURL("http://localhost:" + this.port));
		this.page = this.context.newPage();
		this.page.onPageError(this.scriptErrors::add);
		this.page.onConsoleMessage((message) -> {
			if (message.text().contains("Content Security Policy")) {
				this.scriptErrors.add(message.text());
			}
		});
		this.page.navigate("/");
	}

	@AfterEach
	void closePage() {
		this.context.close();
		assertThat(this.scriptErrors).isEmpty();
	}

	@Test
	void aNewCustomerRegistersAndGetsAnEmptyWallet() {
		button("Create an account").click();
		this.page.getByLabel("Full name").fill("Liza Ramos");
		field("Mobile number").fill(local(WalletApi.newMobileNumber()));
		password().fill(WalletApi.PASSWORD);
		button("Create account").click();

		assertThat(heading("Liza Ramos")).isVisible();
		assertThat(balance()).hasText("₱0.00");
		assertThat(this.page.getByText("No entries yet")).isVisible();
	}

	@Test
	void aCustomerCopiesTheirNumberToShareIt() {
		this.context.grantPermissions(List.of("clipboard-read", "clipboard-write"));
		this.wallet.openAccount("Number Sharer");
		logInAs("Number Sharer");

		button("Copy your mobile number").click();

		assertThat(this.page.getByText("Copied", exact())).isVisible();
		assertThat(status("Your mobile number is copied.")).hasCount(1);
		assertThat(this.page.evaluate("navigator.clipboard.readText()"))
			.isEqualTo(local(this.wallet.mobileNumberOf("Number Sharer")).replace(" ", ""));
	}

	@Test
	void showsTheDetailsOfAnEntry() {
		UUID account = this.wallet.openAccountWith("Detail Reader", "100.00");
		UUID friend = this.wallet.openAccount("Friend");
		String reference = WalletApi.read(
				this.wallet.transferWithNote(WalletApi.newKey(), account, friend, "12.50", "Merienda"),
				"$.transactionId");
		logInAs("Detail Reader");

		button("Sent to Fr•••").click();

		Locator details = this.page.locator(".desk");
		assertThat(details.getByRole(AriaRole.HEADING)).hasText("Sent to Fr•••");
		assertThat(details).containsText("₱12.50");
		assertThat(details).containsText("Merienda");
		assertThat(details).containsText("₱87.50");
		assertThat(details).containsText(reference);
		button("Close").click();
		assertThat(button("Send money")).isVisible();
	}

	/** People look up what they paid last time while they fill in a form. */
	@ParameterizedTest
	@CsvSource({ "Send money, Cash in, Close", "Send money, Statement, Close", "Send money, Block Fo••• A., Not now",
			"Ask for money, Cash in, Close", "Cash out, Cash in, Close" })
	void lookingAtSomethingElseKeepsAHalfFilledForm(String form, String elsewhere, String close) {
		String person = "Form " + form + " " + elsewhere;
		this.wallet.openAccountWith(person, "100.00");
		this.wallet.askForMoney(WalletApi.newKey(), this.wallet.openAccount("Form Asker"), person, "5.00", "");
		logInAs(person);
		button(form).click();
		field("Amount").fill("12.");

		button(elsewhere).click();
		assertThat(field("Amount")).hasCount(0);
		button(close).click();

		assertThat(field("Amount")).hasValue("12.");
		button("Cancel").click();
		assertThat(button("Send money")).isVisible();
	}

	@Test
	void lookingAtAnEntryKeepsAPaymentThatWasNotSent() {
		UUID account = this.wallet.openAccountWith("Form Reviewer", "100.00");
		this.wallet.openAccount("Friend");
		logInAs("Form Reviewer");
		button("Send money").click();
		enterPayment("Friend", "20");
		assertThat(heading("Check the details")).isVisible();

		button("Cash in").click();
		button("Statement").click();
		button("Close").click();
		assertThat(heading("Check the details")).isVisible();
		button("Send ₱20.00").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("80.00");
		button("Cash in").click();
		button("Close").click();
		assertThat(this.page.getByText("Posted", exact())).hasCount(0);
		assertThat(button("Send money")).isVisible();
	}

	/** The form may be for the same person and the same money. */
	@Test
	void payingARequestDropsAHalfFilledForm() {
		this.wallet.openAccountWith("Form Payer", "100.00");
		this.wallet.askForMoney(WalletApi.newKey(), this.wallet.openAccount("Form Friend"), "Form Payer", "5.00", "");
		logInAs("Form Payer");
		button("Send money").click();
		field("Amount").fill("5");

		button("Pay ₱5.00 to Fo••• F.").click();
		button("Pay ₱5.00").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		button("Done").click();

		assertThat(button("Send money")).isVisible();
	}

	/** The form would send the same money again, with a key of its own. */
	@Test
	void aRequestWithAnUnknownResultDropsAHalfFilledForm() {
		this.wallet.openAccountWith("Form Loser", "100.00");
		this.wallet.askForMoney(WalletApi.newKey(), this.wallet.openAccount("Form Friend"), "Form Loser", "5.00", "");
		loseTheFirstReplyTo(REQUESTS + "/*/payment");
		logInAs("Form Loser");
		button("Send money").click();
		field("Amount").fill("5");
		button("Pay ₱5.00 to Fo••• F.").click();
		button("Pay ₱5.00").click();
		assertThat(button("Try again")).isVisible();

		button("Close").click();

		assertThat(button("Send money")).isFocused();
		assertThat(balance()).hasText("₱95.00");
	}

	@Test
	void theAgentCashesInAndTheCustomerPaysAFriend() {
		this.wallet.openAccount("Web Ana");
		this.wallet.openAccount("Web Ben");

		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(heading("Counter")).isVisible();
		enterPayment("Web Ana", "1,500");
		assertThat(this.page.getByText("We••• A.")).isVisible();
		assertThat(this.page.locator(".desk")).containsText("You can take a cash-in back for 15 minutes");
		assertThat(this.page.locator(".desk")).not().containsText("can’t be undone");
		button("Cash in ₱1,500.00").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		button("Log out").click();

		logInAs("Web Ana");
		assertThat(balance()).hasText("₱1,500.00");
		assertThat(entries().first()).containsText("Cash in");
		button("Send money").click();
		this.page.getByLabel("Note (optional)").fill("Para sa <b>tanghalian</b>");
		enterPayment("Web Ben", "120.75");
		assertThat(this.page.getByText("We••• B.")).isVisible();
		assertThat(this.page.locator(".desk")).containsText("This can’t be undone. Make sure the name matches.");
		button("Send ₱120.75").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		button("Done").click();
		assertThat(balance()).hasText("₱1,379.25");
		assertThat(entries()).hasCount(2);
		assertThat(entries().first()).containsText("Sent to We••• B.");
		assertThat(entries().first()).containsText("−120.75");
		assertThat(entries().first()).containsText("1,379.25");
		button("Log out").click();

		logInAs("Web Ben");
		assertThat(balance()).hasText("₱120.75");
		assertThat(entries().first()).containsText("From We••• A.");
		assertThat(entries().first()).containsText("Para sa <b>tanghalian</b>");
		assertThat(entries().first()).containsText("+120.75");
	}

	@Test
	void theAgentTakesBackAWrongCashIn() {
		UUID account = this.wallet.openAccountWith("Wrong Amount", "5000.00");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(entries().first()).containsText("Wr••• A.");

		button("Take back ₱5,000.00 from Wr••• A.").click();
		assertThat(heading("Take back this cash-in?")).isVisible();
		button("Take back ₱5,000.00").click();

		assertThat(entries().first()).containsText("Cash in, taken back");
		assertThat(heading("Cash in for a customer")).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("0.00");
		button("Log out").click();
		logInAs("Wrong Amount");
		assertThat(entries().first()).containsText("Cash-in taken back");
	}

	@ParameterizedTest
	@CsvSource({ "Cash in, Amount, Cash in for a customer", "Cash out, Code, Cash out for a customer" })
	void theAgentReturnsToTheirFormAfterATakeBack(String mode, String field, String heading) {
		cashInAsNewAgent("Taker " + mode, 2);
		button(mode).click();
		field(field).fill("123");
		button("Take back ₱2.00 from Ta••• C.").click();
		button("Keep it").click();
		assertThat(heading(heading)).isVisible();
		assertThat(field(field)).hasValue("123");
		assertThat(button(mode)).hasAttribute("aria-pressed", "true");

		button("Take back ₱2.00 from Ta••• C.").click();
		button(mode).click();
		assertThat(field(field)).hasValue("123");

		button("Take back ₱2.00 from Ta••• C.").click();
		button("Take back ₱2.00").click();
		assertThat(entries().first()).containsText("Cash in, taken back");
		assertThat(heading(heading)).isVisible();
		assertThat(field(field)).hasValue("123");
		assertThat(button(mode)).hasAttribute("aria-pressed", "true");
	}

	@Test
	void theAgentGetsAnEmptyFormAfterAReceipt() {
		cashInAsNewAgent("Taker Receipt", 1);
		assertThat(heading("Counter")).isVisible();
		enterPayment("Taker Receipt's Customer", "300");
		button("Cash in ₱300.00").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();

		button("Take back ₱1.00 from Ta••• C.").click();
		button("Keep it").click();

		assertThat(heading("Cash in for a customer")).isVisible();
		assertThat(field("Amount")).hasValue("");
	}

	@Test
	void theApiDocumentationOpens() {
		this.page.navigate("http://localhost:" + this.port + "/swagger-ui.html");

		assertThat(this.page.getByText("/api/recipient-lookups")).isVisible(SOON);
		assertThat(button("Authorize")).isVisible();
	}

	@Test
	void theCounterAddsUpTheCashDrawer() {
		this.wallet.openAccountWith("Drawer Customer", "1.00");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		Locator change = this.page.locator(".drawer dd").last();
		assertThat(change).containsText("+");
		BigDecimal before = new BigDecimal(change.innerText().replace(",", ""));

		enterPayment("Drawer Customer", "100");
		button("Cash in ₱100.00").click();

		assertThat(change).hasText("+%,.2f".formatted(before.add(new BigDecimal("100"))));
	}

	@Test
	void theAgentLooksAtTheCashDrawerOfAnEarlierDay() {
		cashInAsNewAgent("Drawer Historian", 1);
		assertThat(drawer()).hasText(new String[] { "1.00", "0.00", "+1.00" });
		assertThat(this.page.getByText(TAKEN_BACK_LATER)).isHidden();

		this.page.getByLabel("Day").selectOption("Yesterday");

		assertThat(drawer()).hasText(new String[] { "0.00", "0.00", "+0.00" });
		assertThat(this.page.getByText(TAKEN_BACK_LATER)).isVisible();
		this.page.getByLabel("Day").selectOption("Today");
		assertThat(drawer()).hasText(new String[] { "1.00", "0.00", "+1.00" });
		assertThat(this.page.getByText(TAKEN_BACK_LATER)).isHidden();
	}

	/** At 23:58 and 00:01 in Manila it is the same day in UTC. */
	@Test
	void theDaysOfTheCashDrawerFollowManilaOnAPageLeftOpen() {
		List<String> days = new ArrayList<>();
		this.page.onRequest((request) -> {
			if (Pattern.matches(".*/counter/(today|days/.*)", request.url())) {
				days.add(request.url().replaceFirst(".*/counter/", ""));
			}
		});
		this.page.clock().setFixedTime("2026-12-24T15:58:00Z");
		this.page.reload();
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(this.page.getByLabel("Day").locator("option")).hasText(new String[] { "Today", "Yesterday",
				"2 days ago", "3 days ago", "4 days ago", "5 days ago", "6 days ago" });
		this.page.getByLabel("Day").selectOption("Yesterday");
		assertThat(this.page.getByText("23 Dec 2026. " + TAKEN_BACK_LATER)).isVisible();

		this.page.clock().setFixedTime("2026-12-24T16:01:00Z");
		this.page.getByLabel("Day").selectOption("Today");
		this.page.getByLabel("Day").selectOption("Yesterday");
		assertThat(this.page.getByText("24 Dec 2026. " + TAKEN_BACK_LATER)).isVisible();
		this.page.getByLabel("Day").selectOption("6 days ago");
		assertThat(this.page.getByText("19 Dec 2026. " + TAKEN_BACK_LATER)).isVisible();

		assertThat(days).containsExactly("today", "days/2026-12-23", "today", "days/2026-12-24", "days/2026-12-19");
	}

	@Test
	void theCashDrawerReturnsToTodayAfterACashIn() {
		cashInAsNewAgent("Drawer Returner", 1);
		this.page.getByLabel("Day").selectOption("Yesterday");
		assertThat(drawer().first()).hasText("0.00");

		enterPayment("Drawer Returner's Customer", "99");
		button("Cash in ₱99.00").click();

		assertThat(drawer().first()).hasText("100.00");
		assertThat(this.page.getByLabel("Day")).hasValue("0");
		assertThat(this.page.getByText(TAKEN_BACK_LATER)).isHidden();
	}

	@Test
	void theCashDrawerReturnsToTodayAfterATakeBack() {
		cashInAsNewAgent("Drawer Undoer", 1);
		this.page.getByLabel("Day").selectOption("Yesterday");
		assertThat(drawer().first()).hasText("0.00");

		entries().first().getByRole(AriaRole.BUTTON).click();
		button("Take back ₱1.00").click();

		assertThat(drawer()).hasText(new String[] { "1.00", "1.00", "+0.00" });
		assertThat(this.page.getByLabel("Day")).hasValue("0");
	}

	@Test
	void aSlowCashDrawerOfAnotherDayIsIgnored() {
		cashInAsNewAgent("Drawer Hurry", 1);
		assertThat(drawer().first()).hasText("1.00");
		Runnable answer = holdTheAnswerFrom("**/api/counter/days/*",
				() -> this.page.getByLabel("Day").selectOption("Yesterday"));
		// Until the answer is there, the figures of today must not look like those of yesterday.
		assertThat(drawer().first()).hasText("");

		this.page.getByLabel("Day").selectOption("Today");
		assertThat(drawer().first()).hasText("1.00");
		answer.run();

		assertThat(drawer().first()).hasText("1.00");
	}

	@Test
	void saysWhenTheCashDrawerCannotBeLoaded() {
		cashInAsNewAgent("Drawer Offline", 1);
		assertThat(drawer().first()).hasText("1.00");
		this.page.route("**/api/counter/{today,days/*}", Route::abort);

		button("Refresh the cash drawer").click();

		Locator alert = this.page.getByRole(AriaRole.ALERT);
		assertThat(alert).hasText("Can’t load the cash drawer of this day. Try again.");
		assertThat(drawer()).hasText(new String[] { "", "", "" });
		assertThat(entries()).hasCount(1);
		this.page.unroute("**/api/counter/{today,days/*}");
		button("Refresh the cash drawer").click();
		assertThat(drawer().first()).hasText("1.00");
		assertThat(alert).isHidden();
	}

	@Test
	void theAgentLoadsOlderEntriesOnRequest() {
		cashInAsNewAgent("Counter Reader", 53);
		assertThat(entries()).hasCount(50);
		assertThat(this.page.locator(".entry-amount").first()).hasText("+53.00");

		button("Show older entries").press("Enter");

		assertThat(entries()).hasCount(53);
		assertThat(this.page.locator(".entry-amount").last()).hasText("+1.00");
		assertThat(button("Show older entries")).isHidden();
		assertThat(entries().nth(50)).isFocused();
	}

	@Test
	void theAgentWhoTypesDuringASlowOlderPageKeepsTheirPlace() {
		cashInAsNewAgent("Counter Typist", 53);
		assertThat(entries()).hasCount(50);
		Runnable answer = holdTheAnswerFrom(OLDER_AT_COUNTER, () -> button("Show older entries").click());

		field("Amount").focus();
		answer.run();

		assertThat(entries()).hasCount(53);
		assertThat(field("Amount")).isFocused();
	}

	@Test
	void theListOfTheAgentStartsAgainAfterACashIn() {
		cashInAsNewAgent("Counter Restarter", 53);
		button("Show older entries").click();
		assertThat(entries()).hasCount(53);

		enterPayment("Counter Restarter's Customer", "99");
		button("Cash in ₱99.00").click();

		assertThat(this.page.locator(".entry-amount").first()).hasText("+99.00");
		assertThat(entries()).hasCount(50);
		button("Show older entries").click();
		assertThat(entries()).hasCount(54);
	}

	@Test
	void olderEntriesThatArriveAfterATakeBackAreIgnored() {
		cashInAsNewAgent("Counter Regretter", 53);
		assertThat(entries()).hasCount(50);
		Runnable answer = holdTheAnswerFrom(OLDER_AT_COUNTER, () -> button("Show older entries").click());

		entries().first().getByRole(AriaRole.BUTTON).click();
		button("Take back ₱53.00").click();
		assertThat(entries().first()).containsText("Cash in, taken back");
		answer.run();

		assertThat(entries()).hasCount(50);
		button("Show older entries").click();
		assertThat(entries()).hasCount(53);
	}

	@Test
	void saysWhenOlderEntriesOfTheAgentCannotBeLoaded() {
		cashInAsNewAgent("Counter Offline", 53);
		assertThat(entries()).hasCount(50);
		this.page.route(OLDER_AT_COUNTER, Route::abort);

		button("Show older entries").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("Can’t load older entries. Try again.");
		assertThat(entries()).hasCount(50);
		this.page.unroute(OLDER_AT_COUNTER);
		button("Show older entries").click();
		assertThat(entries()).hasCount(53);
		assertThat(this.page.getByRole(AriaRole.ALERT)).isHidden();
	}

	@Test
	void theAgentCannotTakeBackMoneyThatWasSpent() {
		UUID account = this.wallet.openAccountWith("Quick Spender", "700.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Friend"), "1.00");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);

		button("Take back ₱700.00 from Qu••• S.").click();
		button("Take back ₱700.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("The customer already spent some of this money");
		button("Keep it").click();
		assertThat(heading("Cash in for a customer")).isVisible();
	}

	@Test
	void aCustomerExchangesACodeForCash() {
		UUID account = this.wallet.openAccountWith("Cash Taker", "1000.00");
		logInAs("Cash Taker");
		button("Cash out").click();
		field("Amount").fill("1000.01");
		button("Get a code").click();
		assertThat(field("Amount")).hasAccessibleDescription("You have ₱1,000.00. Enter a smaller amount.");
		field("Amount").fill("400");
		button("Get a code").click();
		assertThat(this.page.getByText("For ₱400.00, until")).isVisible();
		String code = this.page.locator(".cash-code").innerText();
		button("Log out").click();

		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		enterCode("Cash Taker", code);
		assertThat(this.page.getByText("Give ₱400.00 to Ca••• T.")).isVisible();
		assertThat(entries().first()).containsText("Cash out");
		assertThat(entries().first()).containsText("−400.00");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("600.00");

		button("Done").click();
		enterCode("Cash Taker", code);
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Don’t pay out any cash");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("600.00");
	}

	@Test
	void theAgentIsToldNotToPayOutMoreThanTheDailyLimit() {
		UUID account = this.wallet.openAccountWith("Limit Taker", "90000.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Friend"), "30000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Limit Taker", account, "20000.01"), "$.code");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);

		enterCode("Limit Taker", code);

		assertThat(this.page.getByRole(AriaRole.ALERT))
			.hasText("This is more than the customer can still take out today. Don’t pay out any cash.");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("60000.00");
	}

	@Test
	void theCustomerSeesThatTheirCodeWasUsed() {
		this.wallet.openAccountWith("Cash Watcher", "1000.00");
		logInAs("Cash Watcher");
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();
		String code = this.page.locator(".cash-code").innerText().replace(" ", "");

		this.wallet.cashOut(WalletApi.newKey(), "Cash Watcher", code);

		assertThat(this.page.getByText("The agent should now give you ₱400.00.")).isVisible(SOON);
		button("Done").click();
		assertThat(balance()).hasText("₱600.00");
	}

	@Test
	void theCustomerSeesThatTheirCodeExpired() {
		this.wallet.openAccountWith("Cash Sleeper", "1000.00");
		logInAs("Cash Sleeper");
		this.page.route("**/api/cash-out-codes/*", (route) -> route.fulfill(new Route.FulfillOptions()
			.setContentType("application/json")
			.setBody("{\"status\":\"EXPIRED\"}")));
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();

		assertThat(this.page.getByText("This code no longer works.")).isVisible(SOON);
		assertThat(button("Cancel this code")).isHidden();
	}

	@Test
	void aCustomerCancelsACode() {
		UUID account = this.wallet.openAccountWith("Cash Regret", "1000.00");
		logInAs("Cash Regret");
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();
		String code = this.page.locator(".cash-code").innerText().replace(" ", "");

		button("Cancel this code").click();

		assertThat(button("Send money")).isVisible();
		this.wallet.cashOut(WalletApi.newKey(), "Cash Regret", code);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("1000.00");
	}

	@Test
	void aCustomerCancelsTheirCodeAfterAReload() {
		UUID account = this.wallet.openAccountWith("Code Reloader", "1000.00");
		logInAs("Code Reloader");
		assertThat(balance()).isVisible();
		assertThat(openCode()).isHidden();
		String code = getCode();
		assertThat(this.page.getByText("You can see this code again with View in your wallet, "
				+ "until you log out or reload the page.")).isVisible();
		reloadAnyway();
		assertThat(openCode()).containsText(
				Pattern.compile("You have a cash-out code for ₱400\\.00, until \\d{1,2}:\\d{2}\\s[AP]M\\."));

		viewCode().click();
		assertThat(heading("Your cash-out code")).isVisible();
		assertThat(this.page.locator(".cash-code")).isHidden();
		assertThat(this.page.getByText(
				"The code can’t be shown again. If you don’t have it, cancel it and get a new one.")).isVisible();
		assertThat(this.page.getByText("If you did not ask for this code, change your password under Security."))
			.isVisible();
		assertThat(this.page.getByText("You can see this code again")).isHidden();
		button("Cancel this code").click();

		assertThat(button("Send money")).isVisible();
		assertThat(openCode()).isHidden();
		this.wallet.cashOut(WalletApi.newKey(), "Code Reloader", code);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("1000.00");
	}

	@Test
	void aCodeUsedAfterAReloadIsShownAsUsed() {
		this.wallet.openAccountWith("Code Returner", "1000.00");
		logInAs("Code Returner");
		String code = getCode();
		this.page.reload();
		viewCode().click();
		assertThat(heading("Your cash-out code")).isVisible();

		this.wallet.cashOut(WalletApi.newKey(), "Code Returner", code);

		assertThat(this.page.getByText("The agent should now give you ₱400.00.")).isVisible(SOON);
		button("Done").click();
		assertThat(balance()).hasText("₱600.00");
		assertThat(openCode()).isHidden();
	}

	/** The page still shows a code that the agent has used, and the customer cancels it before the page knows. */
	@Test
	void aCodeUsedJustBeforeItIsCancelledAfterAReloadIsShownAsUsed() {
		this.wallet.openAccountWith("Code Crosser", "1000.00");
		logInAs("Code Crosser");
		String code = getCode();
		this.page.reload();
		assertThat(openCode()).isVisible();
		this.wallet.cashOut(WalletApi.newKey(), "Code Crosser", code);

		viewCode().click();
		button("Cancel this code").click();

		assertThat(this.page.getByText("The agent should now give you ₱400.00.")).isVisible();
	}

	@Test
	void aRefreshDoesNotReplaceTheDigitsOfACode() {
		this.wallet.openAccountWith("Code Reader", "1000.00");
		logInAs("Code Reader");
		String code = getCode();

		this.page.waitForResponse("**/api/cash-out-codes", () -> button("Refresh").click());
		this.page.waitForTimeout(200);

		assertThat(this.page.locator(".cash-code")).hasText(shown(code));
		assertThat(this.page.getByRole(AriaRole.ALERT)).isHidden();
		assertThat(openCode()).isHidden();
		button("Done").click();
		assertThat(openCode()).isVisible();
	}

	/** The customer may already be at the counter. */
	@ParameterizedTest
	@ValueSource(strings = { "Done", "Cash in", "Statement", "Security" })
	void theDigitsOfACodeCanBeSeenAgain(String elsewhere) {
		String person = "Digits " + elsewhere;
		this.wallet.openAccountWith(person, "1000.00");
		logInAs(person);
		String code = getCode();

		button(elsewhere).click();
		switch (elsewhere) {
			case "Cash in", "Statement" -> button("Close").click();
			case "Security" -> button("Back to wallet").click();
			default -> {
			}
		}
		viewCode().click();

		assertThat(this.page.locator(".cash-code")).hasText(shown(code));
		assertThat(this.page.getByText("You can see this code again")).isVisible();
		String stored = (String) this.page
			.evaluate("JSON.stringify([{ ...sessionStorage }, { ...localStorage }, history.state, location.href])");
		assertThat(stored).doesNotContain(code).doesNotContain(shown(code));
	}

	@ParameterizedTest
	@ValueSource(strings = { "Log out", "Idle" })
	void theDigitsOfACodeAreForgottenAfterALogout(String way) {
		String person = "Digits " + way;
		this.wallet.openAccountWith(person, "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs(person);
		getCode();
		button("Done").click();

		if (way.equals("Idle")) {
			// Longer than the code works.
			letTheLoginGoIdle(11);
		}
		else {
			button("Log out").click();
		}
		logInAs(person);
		viewCode().click();

		assertThat(heading("Your cash-out code")).isVisible();
		assertThat(this.page.locator(".cash-code")).isHidden();
		assertThat(asksBeforeAReload()).isFalse();
	}

	/** The customer stands in a queue, and may have closed the slip. */
	@Test
	void theDigitsOfAClosedCodeOutliveTheIdleLimit() {
		this.wallet.openAccountWith("Digits Queue", "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Digits Queue");
		String code = getCode();
		button("Done").click();
		assertThat(viewCode()).isVisible();

		this.page.clock().runFor(6 * 60_000);
		viewCode().click();

		assertThat(this.page.locator(".cash-code")).hasText(shown(code));
	}

	/** The server then ends no login, and also not the code. */
	@Test
	void theDigitsOfACodeStayAfterLoggingOutADeviceThatIsAlreadyGone() {
		this.wallet.openAccountWith("Digits Laptop", "1000.00");
		logInAs("Digits Laptop");
		// Not a login of the server any more, but still in a list from before.
		String session = "{\"id\":\"00000000-0000-4000-8000-000000000000\",\"device\":\"Laptop\","
				+ "\"createdAt\":\"2026-12-24T00:00:00Z\",\"current\":false}";
		String code = getCode();
		this.page.route("**/api/sessions", (route) -> route.fulfill(new Route.FulfillOptions()
			.setContentType("application/json").setBody("[" + session + "]")));
		button("Security").click();
		Locator logOutDevice = this.page.locator(".devices").getByRole(AriaRole.BUTTON);
		this.page.waitForResponse("**/api/sessions/*", logOutDevice::click);
		button("Back to wallet").click();

		viewCode().click();

		assertThat(this.page.locator(".cash-code")).hasText(shown(code));
	}

	@Test
	void aCodeThatArrivesAfterALogoutIsNotRemembered() {
		this.wallet.openAccountWith("Digits Late", "1000.00");
		logInAs("Digits Late");
		assertThat(balance()).isVisible();
		Runnable answer = holdTheAnswerFrom("**/api/cash-out-codes", () -> {
			button("Cash out").click();
			field("Amount").fill("400");
			button("Get a code").click();
		});
		button("Log out").click();
		logInAs("Digits Late");
		assertThat(openCode()).isVisible();

		answer.run();
		viewCode().click();

		assertThat(heading("Your cash-out code")).isVisible();
		assertThat(this.page.locator(".cash-code")).isHidden();
	}

	@Test
	void aCodeFromAnotherLoginIsShownWithoutTheDigitsOfAnEarlierOne() {
		UUID account = this.wallet.openAccountWith("Digits Twice", "1000.00");
		logInAs("Digits Twice");
		getCode();
		button("Done").click();
		this.wallet.cashOutCodeAs("Digits Twice", account, "300.00");

		button("Refresh").click();
		assertThat(openCode()).containsText("₱300.00");
		viewCode().click();

		assertThat(heading("Your cash-out code")).isVisible();
		assertThat(this.page.locator(".cash-code")).isHidden();
		assertThat(asksBeforeAReload()).isFalse();
	}

	/** Only the page knows the digits, so a reload loses them. */
	@Test
	void reloadingAsksFirstWhileTheDigitsOfACodeAreKnown() {
		this.wallet.openAccountWith("Digits Reloader", "1000.00");
		logInAs("Digits Reloader");
		getCode();
		button("Done").click();
		assertThat(openCode()).isVisible();

		assertThat(asksBeforeAReload()).isTrue();

		assertThat(openCode()).isVisible();
		assertThat(asksBeforeAReload()).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "cancelled", "used", "new password", "other device" })
	void reloadingDoesNotAskAboutACodeThatEnded(String end) {
		String person = "Digits " + end;
		this.wallet.openAccountWith(person, "1000.00");
		this.wallet.tokenOf(person);
		logInAs(person);
		String code = getCode();

		switch (end) {
			case "cancelled" -> {
				button("Cancel this code").click();
				assertThat(openCode()).isHidden();
				assertThat(button("Send money")).isVisible();
			}
			case "used" -> {
				button("Done").click();
				this.wallet.cashOut(WalletApi.newKey(), person, code);
				button("Refresh").click();
				assertThat(balance()).hasText("₱600.00");
				assertThat(openCode()).isHidden();
			}
			case "new password" -> {
				button("Security").click();
				field("Current password").fill(WalletApi.PASSWORD);
				field("New password").fill("a-brand-new-password");
				button("Change password").click();
				assertThat(this.page.getByText("Your password is changed")).isVisible();
			}
			default -> {
				button("Security").click();
				button("Log out Unknown device").click();
				assertThat(this.page.getByRole(AriaRole.LISTITEM)).hasCount(1);
			}
		}

		assertThat(asksBeforeAReload()).isFalse();
	}

	@Test
	void aSlowCancellationAlsoRemovesTheCodeAfterItsSlipWasClosed() {
		this.wallet.openAccountWith("Code Hasty", "1000.00");
		logInAs("Code Hasty");
		getCode();
		List<Route> held = new ArrayList<>();
		this.page.route("**/api/cash-out-codes", (route) -> {
			if (route.request().method().equals("DELETE")) {
				held.add(route);
			}
			else {
				route.resume();
			}
		});
		button("Cancel this code").click();
		this.page.waitForCondition(() -> !held.isEmpty());
		button("Done").click();
		assertThat(openCode()).isVisible();

		held.getFirst().resume();

		assertThat(openCode()).isHidden();
	}

	/** Without this, the customer could open the old code, and give up the new one because the old one ended. */
	@Test
	void theWalletKnowsAChangedCodeWithoutAskingTheServer() {
		UUID account = this.wallet.openAccountWith("Code Changer", "1000.00");
		this.wallet.cashOutCodeAs("Code Changer", account, "300.00");
		logInAs("Code Changer");
		assertThat(openCode()).containsText("₱300.00");
		this.page.route("**/api/cash-out-codes", (route) -> {
			if (route.request().method().equals("GET")) {
				route.abort();
			}
			else {
				route.resume();
			}
		});

		String code = getCode();
		button("Done").click();
		assertThat(openCode()).containsText("₱400.00");
		viewCode().click();
		assertThat(this.page.locator(".cash-code")).hasText(shown(code));
		button("Cancel this code").click();

		assertThat(button("Send money")).isVisible();
		assertThat(openCode()).isHidden();
	}

	/** The answer is from before there was a code, so it says nothing about the new one. */
	@Test
	void aSlowAnswerDoesNotHideANewCode() {
		this.wallet.openAccountWith("Code Racer", "1000.00");
		logInAs("Code Racer");
		assertThat(balance()).isVisible();
		Runnable answer = holdTheAnswerFrom("**/api/cash-out-codes", () -> button("Refresh").click());
		getCode();
		button("Done").click();
		assertThat(openCode()).isVisible();

		answer.run();

		assertThat(openCode()).isVisible();
	}

	@Test
	void theKeyboardFocusStaysNearACodeThatIsGone() {
		UUID account = this.wallet.openAccountWith("Code Keyboard", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Code Keyboard", account, "400.00"), "$.code");
		logInAs("Code Keyboard");
		viewCode().focus();
		this.wallet.cashOut(WalletApi.newKey(), "Code Keyboard", code);

		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");

		assertThat(openCode()).isHidden();
		assertThat(button("Send money")).isFocused();
	}

	@Test
	void saysWhenTheOpenCodeMayBeOutOfDate() {
		UUID account = this.wallet.openAccountWith("Code Unclear", "1000.00");
		this.wallet.cashOutCodeAs("Code Unclear", account, "400.00");
		logInAs("Code Unclear");
		assertThat(openCode()).isVisible();
		this.page.route("**/api/cash-out-codes", Route::abort);

		button("Refresh").click();

		assertThat(this.page.getByRole(AriaRole.ALERT))
			.hasText("Can’t reach the server. What you see may be out of date.");
		assertThat(openCode()).isVisible();
	}

	@ParameterizedTest
	@CsvSource({ "320, 640, 16", "195, 400, 16", "320, 640, 32" })
	void anOpenCodeFitsASmallPhone(int width, int height, int fontSize) {
		String person = "Code Phone " + width + " " + fontSize;
		UUID account = this.wallet.openAccountWith(person, "9999999999.99");
		this.wallet.cashOutCodeAs(person, account, "9999999999.99");
		this.page.setViewportSize(width, height);
		this.page.evaluate("(size) => { document.documentElement.style.fontSize = `${size}px`; }", fontSize);
		logInAs(person);

		assertThat(openCode()).containsText("₱9,999,999,999.99");
		assertIsReadable(openCode().locator("p"), fontSize);
		assertFitsTheWidth(width);

		viewCode().click();
		assertThat(heading("Your cash-out code")).isVisible();
		assertFitsTheWidth(width);
	}

	/** Without the digits there is nothing to show at the counter, so the page need not wait in the queue. */
	@Test
	void aCodeWithoutItsDigitsDoesNotKeepThePageOpen() {
		this.wallet.openAccountWith("Code Forgetter", "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Code Forgetter");
		getCode();
		reloadAnyway();
		viewCode().click();
		assertThat(heading("Your cash-out code")).isVisible();

		this.page.clock().runFor(4 * 60_000);
		assertThat(heading("Your cash-out code")).isVisible();
		this.page.clock().runFor(70_000);

		assertThat(heading("Log in")).isVisible();
	}

	/** The customer may stand in a queue for longer than the page normally stays open. */
	@Test
	void aCodeStaysOnThePageUntilItExpires() {
		this.wallet.openAccountWith("Cash Queue", "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Cash Queue");
		getCode();

		this.page.clock().runFor(8 * 60_000);
		assertThat(button("Stay logged in")).isHidden();
		this.page.clock().runFor(70_000);
		assertThat(this.page.locator(".cash-code")).isVisible();
		assertThat(button("Stay logged in")).isVisible();
		this.page.clock().runFor(60_000);

		assertThat(heading("Log in")).isVisible();
	}

	/** This tells the customer that cash is due, so it must not make way for the login page at once. */
	@Test
	void aCodeUsedAfterALongWaitIsShownAsUsedForAWhile() {
		this.wallet.openAccountWith("Cash Patience", "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Cash Patience");
		String code = getCode();
		this.page.clock().runFor(7 * 60_000);
		this.wallet.cashOut(WalletApi.newKey(), "Cash Patience", code);
		this.page.clock().runFor(4000);
		assertThat(heading("Your code was used")).isVisible();

		this.page.clock().runFor(4 * 60_000);
		assertThat(heading("Your code was used")).isVisible();
		this.page.clock().runFor(2 * 60_000);

		assertThat(heading("Log in")).isVisible();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Done", "Cancel this code", "used", "expired" })
	void aCodeThatIsNoLongerOpenDoesNotKeepThePageOpen(String end) {
		String person = "Cash End " + end;
		this.wallet.openAccountWith(person, "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs(person);
		String code = getCode();

		switch (end) {
			case "used" -> {
				this.wallet.cashOut(WalletApi.newKey(), person, code);
				this.page.clock().runFor(4000);
				assertThat(heading("Your code was used")).isVisible();
			}
			case "expired" -> {
				this.page.route("**/api/cash-out-codes/*", (route) -> route.fulfill(new Route.FulfillOptions()
					.setContentType("application/json")
					.setBody("{\"status\":\"EXPIRED\"}")));
				this.page.clock().runFor(4000);
				assertThat(this.page.getByText("This code no longer works.")).isVisible();
			}
			default -> {
				button(end).click();
				assertThat(button("Send money")).isVisible();
			}
		}
		this.page.clock().runFor(6 * 60_000);

		assertThat(heading("Log in")).isVisible();
	}

	@Test
	void aCodeDoesNotKeepThePageOpenForTheNextPerson() {
		this.wallet.openAccountWith("Cash Leaver", "1000.00");
		this.wallet.openAccount("After Leaver");
		this.page.clock().install();
		this.page.reload();
		logInAs("Cash Leaver");
		getCode();
		button("Log out").click();
		logInAs("After Leaver");
		assertThat(heading("After Leaver")).isVisible();

		this.page.clock().runFor(6 * 60_000);

		assertThat(heading("Log in")).isVisible();
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void aWrongClockDoesNotKeepThePageOpenForLonger(boolean wrongFromTheStart) {
		String person = wrongFromTheStart ? "Clock Behind" : "Clock Set Back";
		this.wallet.openAccountWith(person, "1000.00");
		this.page.clock().install();
		this.page.reload();
		long anHourAgo = System.currentTimeMillis() - 60 * 60_000;
		if (wrongFromTheStart) {
			this.page.clock().setSystemTime(anHourAgo);
		}
		logInAs(person);
		getCode();
		if (!wrongFromTheStart) {
			this.page.clock().setSystemTime(anHourAgo);
		}

		this.page.clock().runFor(9 * 60_000);
		assertThat(this.page.locator(".cash-code")).isVisible();
		this.page.clock().runFor(60_000);

		assertThat(heading("Log in")).isVisible();
	}

	@Test
	void aCodeThatCouldNotBeCancelledStaysOnThePage() {
		this.wallet.openAccountWith("Cash Offline", "1000.00");
		logInAs("Cash Offline");
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();
		this.page.route("**/api/cash-out-codes", (route) -> {
			if (route.request().method().equals("DELETE")) {
				route.abort();
			}
			else {
				route.resume();
			}
		});

		button("Cancel this code").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("The code may still work");
		assertThat(this.page.locator(".cash-code")).isVisible();
	}

	@Test
	void aCodeUsedJustBeforeItIsCancelledIsShownAsUsed() {
		this.wallet.openAccountWith("Cash Crossing", "1000.00");
		logInAs("Cash Crossing");
		String code = getCode();
		// Without an answer until then, the page can't know about the cash-out when the customer cancels.
		AtomicInteger cancellations = new AtomicInteger();
		this.page.onRequest((request) -> {
			if (request.method().equals("DELETE")) {
				cancellations.incrementAndGet();
			}
		});
		this.page.route("**/api/cash-out-codes/*", (route) -> {
			if (cancellations.get() == 0) {
				route.abort();
			}
			else {
				route.resume();
			}
		});
		this.wallet.cashOut(WalletApi.newKey(), "Cash Crossing", code);

		button("Cancel this code").click();

		assertThat(this.page.getByText("The agent should now give you ₱400.00.")).isVisible();
		button("Done").click();
		assertThat(balance()).hasText("₱600.00");
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void aCodeUsedDuringASlowCancellationIsShownAsUsed(boolean answered) {
		String person = answered ? "Cash Slow Cancel" : "Cash Lost Cancel";
		this.wallet.openAccountWith(person, "1000.00");
		logInAs(person);
		String code = getCode();
		List<Route> held = new ArrayList<>();
		this.page.route("**/api/cash-out-codes", held::add);
		button("Cancel this code").click();
		this.page.waitForCondition(() -> !held.isEmpty());

		this.wallet.cashOut(WalletApi.newKey(), person, code);

		Locator instruction = this.page.getByText("The agent should now give you ₱400.00.");
		assertThat(instruction).isVisible(SOON);
		if (answered) {
			this.page.waitForResponse("**/api/cash-out-codes", held.getFirst()::resume);
		}
		else {
			held.getFirst().abort();
		}
		this.page.waitForTimeout(200);
		assertThat(instruction).isVisible();
		button("Done").click();
		button("Statement").click();
		assertThat(heading("Download a statement")).isVisible();
	}

	@Test
	void aCancellationDoesNotHideThatTheCodeMayHaveBeenUsed() {
		this.wallet.openAccountWith("Cash Unsure", "1000.00");
		logInAs("Cash Unsure");
		String code = getCode();
		this.page.route("**/api/cash-out-codes/*", Route::abort);
		this.wallet.cashOut(WalletApi.newKey(), "Cash Unsure", code);

		button("Cancel this code").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("may have used it before you cancelled");
		assertThat(button("Cancel this code")).isHidden();
		this.page.unroute("**/api/cash-out-codes/*");
		assertThat(this.page.getByText("The agent should now give you ₱400.00.")).isVisible(SOON);
	}

	@Test
	void aSlowReviewDoesNotReplaceWhatThePersonOpenedNext() {
		this.wallet.openAccountWith("Changed Mind", "500.00");
		this.wallet.openAccount("Friend");
		logInAs("Changed Mind");
		Runnable answer = holdTheAnswerFrom("**/api/recipient-lookups", () -> {
			button("Send money").click();
			enterPayment("Friend", "200");
		});

		button("Cancel").click();
		button("Statement").click();
		answer.run();

		assertThat(heading("Download a statement")).isVisible();
	}

	@Test
	void aSlowReviewDoesNotAppearAfterTheAgentClearedTheForm() {
		this.wallet.openAccount("Walked Away");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(heading("Counter")).isVisible();
		Runnable answer = holdTheAnswerFrom("**/api/recipient-lookups", () -> enterPayment("Walked Away", "200"));

		button("Clear").click();
		answer.run();

		assertThat(heading("Cash in for a customer")).isVisible();
	}

	@Test
	void aCodeOnItsWayIsAlwaysShown() {
		this.wallet.openAccountWith("Code Waiter", "1000.00");
		logInAs("Code Waiter");
		assertThat(balance()).isVisible();
		Runnable answer = holdTheAnswerFrom("**/api/cash-out-codes", () -> {
			button("Cash out").click();
			field("Amount").fill("400");
			button("Get a code").click();
		});

		assertThat(button("Cancel")).isDisabled();
		button("Statement").click();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Wait for the answer");
		answer.run();

		assertThat(this.page.locator(".cash-code")).isVisible();
		button("Statement").click();
		assertThat(heading("Download a statement")).isVisible();
	}

	@Test
	void aSlowCancellationDoesNotReplaceWhatThePersonOpenedNext() {
		this.wallet.openAccountWith("Cancel Waiter", "1000.00");
		logInAs("Cancel Waiter");
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();
		assertThat(this.page.locator(".cash-code")).isVisible();
		Runnable answer = holdTheAnswerFrom("**/api/cash-out-codes", () -> button("Cancel this code").click());

		button("Done").click();
		button("Statement").click();
		answer.run();

		assertThat(heading("Download a statement")).isVisible();
	}

	@Test
	void theCashOutFormCanBeLeftAfterALostReply() {
		this.wallet.openAccountWith("Code Offline", "1000.00");
		logInAs("Code Offline");
		assertThat(balance()).isVisible();
		this.page.route("**/api/cash-out-codes", Route::abort);
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Can’t reach the server");

		button("Cancel").click();

		assertThat(button("Send money")).isVisible();
	}

	@Test
	void noCodeIsMadeAfterCancellingDuringTheCheck() {
		this.wallet.openAccountWith("Code Quitter", "1000.00");
		logInAs("Code Quitter");
		AtomicInteger codes = new AtomicInteger();
		this.page.onRequest((request) -> {
			if (request.method().equals("POST") && request.url().endsWith("/api/cash-out-codes")) {
				codes.incrementAndGet();
			}
		});
		Runnable answer = holdTheAnswerFrom("**/api/transfer-limit", () -> {
			button("Cash out").click();
			field("Amount").fill("400");
			button("Get a code").click();
		});

		button("Cancel").click();
		answer.run();

		assertThat(button("Send money")).isVisible();
		assertThat(codes).hasValue(0);
	}

	@Test
	void aCashOutWithALostReplyIsPaidOutOnce() {
		UUID account = this.wallet.openAccountWith("Cash Retry", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Cash Retry", account, "400.00"), "$.code");
		AtomicInteger requests = new AtomicInteger();
		this.page.route("**/api/cash-outs", (route) -> {
			if (requests.incrementAndGet() == 1) {
				route.fetch();
				route.abort();
			}
			else {
				route.resume();
			}
		});
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		enterCode("Cash Retry", code);

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		assertThat(field("Code")).not().isEditable();
		button("Try again").click();

		assertThat(this.page.getByText("Give ₱400.00 to Ca••• R.")).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("600.00");
	}

	@Test
	void tooManyAttemptsDoNotHideThatACashOutMayHaveGoneThrough() {
		UUID account = this.wallet.openAccountWith("Cash Limited", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Cash Limited", account, "400.00"), "$.code");
		List<String> keys = new ArrayList<>();
		this.page.route("**/api/cash-outs", (route) -> {
			keys.add(route.request().headers().get("idempotency-key"));
			if (keys.size() == 1) {
				route.fetch();
				route.abort();
			}
			else if (keys.size() == 2) {
				route.fulfill(new Route.FulfillOptions().setStatus(429)
					.setHeaders(Map.of("Retry-After", "900"))
					.setContentType("application/problem+json")
					.setBody("{\"title\":\"Too many attempts\"}"));
			}
			else {
				route.resume();
			}
		});
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		enterCode("Cash Limited", code);
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");

		button("Try again").click();

		Locator alert = this.page.locator(".desk").getByRole(AriaRole.ALERT);
		assertThat(alert).containsText("Try again in 15 minutes.");
		assertThat(alert).containsText("may or may not have gone through");
		assertThat(alert).not().containsText("Don’t pay out any cash");
		assertThat(field("Code")).not().isEditable();
		button("Cash in").click();
		assertThat(field("Code")).isVisible();
		button("Try again").click();
		assertThat(this.page.getByText("Give ₱400.00 to Ca••• L.")).isVisible();
		assertThat(keys).hasSize(3);
		assertThat(Set.copyOf(keys)).hasSize(1);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("600.00");
	}

	@Test
	void aPaymentWithALostReplyCanBeRetriedWithoutPayingTwice() {
		UUID account = this.wallet.openAccountWith("Lost Reply", "500.00");
		this.wallet.openAccount("Friend");
		AtomicInteger requests = new AtomicInteger();
		// The server posts the payment, but the first reply never reaches the browser.
		this.page.route(PAYMENTS, (route) -> {
			if (requests.incrementAndGet() == 1) {
				route.fetch();
				route.abort();
			}
			else {
				route.resume();
			}
		});
		logInAs("Lost Reply");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		button("Try again").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(requests).hasValue(2);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void aLostReplyIsStillShownAfterClickingSomethingElse() {
		UUID account = this.wallet.openAccountWith("Impatient Payer", "500.00");
		this.wallet.openAccount("Friend");
		List<String> keys = new ArrayList<>();
		List<Route> held = holdTheFirstReplyTo(PAYMENTS, keys);
		logInAs("Impatient Payer");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		this.page.waitForCondition(() -> !held.isEmpty());

		button("Cash in").click();
		held.getFirst().abort();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		for (String elsewhere : List.of("Cash in", "Statement", "Security")) {
			button(elsewhere).click();
			assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		}
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(keys).hasSize(2);
		assertThat(keys.getFirst()).isEqualTo(keys.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
		button("Done").click();
		button("Security").click();
		assertThat(heading("Security")).isVisible();
	}

	@Test
	void aLostReplyIsStillShownAfterOpeningSecurity() {
		UUID account = this.wallet.openAccountWith("Security Payer", "500.00");
		this.wallet.openAccount("Friend");
		List<String> keys = new ArrayList<>();
		List<Route> held = holdTheFirstReplyTo(PAYMENTS, keys);
		logInAs("Security Payer");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		this.page.waitForCondition(() -> !held.isEmpty());

		button("Security").click();
		held.getFirst().abort();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(keys).hasSize(2);
		assertThat(keys.getFirst()).isEqualTo(keys.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void theAgentStillSeesALostReplyAfterClickingSomethingElse() {
		UUID account = this.wallet.openAccount("Counter Hurry");
		List<String> keys = new ArrayList<>();
		List<Route> held = holdTheFirstReplyTo("**/api/cash-ins", keys);
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(heading("Counter")).isVisible();
		enterPayment("Counter Hurry", "300");
		button("Cash in ₱300.00").click();
		this.page.waitForCondition(() -> !held.isEmpty());

		button("Cash out").click();
		held.getFirst().abort();

		assertThat(this.page.locator(".desk").getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		assertThat(button("Cash in")).hasAttribute("aria-pressed", "true");
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(keys).hasSize(2);
		assertThat(keys.getFirst()).isEqualTo(keys.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void reloadingDuringAnUnknownResultAsksFirst() {
		UUID account = this.wallet.openAccountWith("Reloading Payer", "500.00");
		this.wallet.openAccount("Friend");
		List<String> keys = new ArrayList<>();
		List<Route> held = holdTheFirstReplyTo(PAYMENTS, keys);
		List<String> questions = new ArrayList<>();
		this.page.onDialog((dialog) -> {
			questions.add(dialog.type());
			dialog.dismiss();
		});
		logInAs("Reloading Payer");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		this.page.waitForCondition(() -> !held.isEmpty());
		held.getFirst().abort();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");

		this.page.evaluate("() => { setTimeout(() => location.reload()); }");
		this.page.waitForCondition(() -> !questions.isEmpty());

		assertThat(questions).containsExactly("beforeunload");
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(keys).hasSize(2);
		assertThat(keys.getFirst()).isEqualTo(keys.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
		this.page.reload();
		assertThat(heading("Reloading Payer")).isVisible();
		assertThat(questions).hasSize(1);
	}

	@Test
	void aLostReplyIsNotShownToTheNextPerson() {
		this.wallet.openAccountWith("Leaving Payer", "500.00");
		this.wallet.openAccount("Next Person");
		List<Route> held = holdTheFirstReplyTo(PAYMENTS, new ArrayList<>());
		logInAs("Leaving Payer");
		button("Send money").click();
		enterPayment("Next Person", "200");
		button("Send ₱200.00").click();
		this.page.waitForCondition(() -> !held.isEmpty());

		button("Log out").click();
		logInAs("Next Person");
		assertThat(heading("Next Person")).isVisible();
		held.getFirst().abort();
		this.page.waitForTimeout(200);

		assertThat(this.page.getByRole(AriaRole.ALERT)).isHidden();
		button("Security").click();
		assertThat(heading("Security")).isVisible();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Reload", "Logout", "Idle" })
	void aLostReplyIsShownAgainAfterThePageWasLeft(String way) {
		String person = way + " Leaver";
		UUID account = this.wallet.openAccountWith(person, "500.00");
		this.wallet.openAccount("Friend");
		this.page.clock().install();
		this.page.reload();
		List<String> sent = new ArrayList<>();
		loseTheFirstReplyTo(PAYMENTS, sent);
		logInAs(person);
		button("Send money").click();
		field("Note (optional)").fill("Para sa <b>merienda</b>");
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		assertThat(button("Try again")).isVisible();

		switch (way) {
			case "Reload" -> reloadAnyway();
			case "Logout" -> {
				button("Log out").click();
				logInAs(person);
			}
			default -> {
				letTheLoginGoIdle();
				logInAs(person);
			}
		}

		assertThat(heading("Check your last payment")).isFocused();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		assertThat(this.page.locator(".slip")).containsText("Fr•••");
		assertThat(this.page.locator(".slip")).containsText("₱200.00");
		assertThat(this.page.locator(".slip")).containsText("Para sa <b>merienda</b>");
		button("Security").click();
		assertThat(heading("Check your last payment")).isFocused();
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(sent).hasSize(2);
		assertThat(sent.getFirst()).isEqualTo(sent.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
		assertThat(balance()).hasText("₱300.00");
		assertNothingIsUnfinishedAfterAReload(person);
	}

	@Test
	void anUnfinishedPaymentWaitsForThePersonWhoMadeIt() {
		UUID account = this.wallet.openAccountWith("Shared First", "500.00");
		this.wallet.openAccountWith("Shared Second", "500.00");
		this.wallet.openAccount("Friend");
		List<String> sent = new ArrayList<>();
		loseTheFirstReplyTo(PAYMENTS, sent);
		logInAs("Shared First");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		assertThat(button("Try again")).isVisible();
		String token = (String) this.page.evaluate("sessionStorage.getItem('wallet.accessToken')");
		button("Log out").click();

		String stored = (String) this.page.evaluate("JSON.stringify(localStorage) + JSON.stringify(sessionStorage)");
		assertThat(stored).contains("wallet.unfinished.")
			.doesNotContain(token, WalletApi.PASSWORD, "Shared",
					this.wallet.mobileNumberOf("Shared First").substring(3),
					this.wallet.mobileNumberOf("Friend").substring(3));
		logInAs("Shared Second");
		assertThat(heading("Shared Second")).isFocused();
		assertThat(button("Try again")).hasCount(0);
		button("Send money").click();
		enterPayment("Friend", "10");
		button("Send ₱10.00").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(sent).hasSize(2);
		button("Log out").click();

		logInAs("Shared First");
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(sent).hasSize(3);
		assertThat(sent.getFirst()).isEqualTo(sent.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void anUnfinishedPaymentThatIsRefusedIsForgotten() {
		UUID account = this.wallet.openAccountWith("Refused Later", "500.00");
		UUID friend = this.wallet.openAccount("Friend");
		this.page.route(PAYMENTS, Route::abort);
		logInAs("Refused Later");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		assertThat(button("Try again")).isVisible();
		this.page.unroute(PAYMENTS);
		this.wallet.transfer(WalletApi.newKey(), account, friend, "400.00");
		reloadAnyway();

		button("Try again").click();

		assertThat(this.page.getByRole(AriaRole.ALERT))
			.hasText("This did not go through. Your balance is too low.");
		assertThat(button("Send ₱200.00")).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("100.00");
		assertNothingIsUnfinishedAfterAReload("Refused Later");
	}

	@Test
	void anUnfinishedPaymentCanBeDismissed() {
		this.wallet.openAccountWith("Dismisser", "500.00");
		this.wallet.openAccount("Friend");
		loseTheFirstReplyTo(PAYMENTS);
		logInAs("Dismisser");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		assertThat(button("Try again")).isVisible();
		assertThat(entries()).hasCount(1);

		button("Close").click();

		assertThat(heading("Check your last payment")).isFocused();
		assertThat(entries()).hasCount(2);
		button("Dismiss").click();
		assertThat(button("Send money")).isFocused();
		assertNothingIsUnfinishedAfterAReload("Dismisser");
	}

	/** The page says to look for it in the entries, so it must be possible to see it there. */
	@Test
	void anUnfinishedPaymentIsNotHiddenByTheFilter() {
		this.wallet.openAccountWith("Filter Leaver", "500.00");
		this.wallet.openAccount("Friend");
		loseTheFirstReplyTo(PAYMENTS);
		logInAs("Filter Leaver");
		this.page.getByLabel("Show", new Page.GetByLabelOptions().setExact(true)).selectOption("IN");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		assertThat(button("Try again")).isVisible();

		button("Close").click();

		assertThat(heading("Check your last payment")).isFocused();
		assertThat(this.page.locator("#direction")).hasValue("BOTH");
		assertThat(entries()).hasCount(2);
		assertThat(entries().first()).containsText("−200.00");
	}

	@Test
	void anUnfinishedPaymentSurvivesALoginThatExpiresDuringTheRetry() {
		UUID account = this.wallet.openAccountWith("Expired Payer", "500.00");
		this.wallet.openAccount("Friend");
		loseTheFirstReplyTo(PAYMENTS);
		logInAs("Expired Payer");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		assertThat(button("Try again")).isVisible();
		this.page.evaluate("sessionStorage.setItem('wallet.accessToken', 'expired')");

		button("Try again").click();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Your login has expired");
		logInAs("Expired Payer");

		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void aReplyAfterLoggingOutSettlesThePayment() {
		this.wallet.openAccountWith("Hasty Leaver", "500.00");
		this.wallet.openAccount("Friend");
		logInAs("Hasty Leaver");
		button("Send money").click();
		enterPayment("Friend", "200");
		Runnable answer = holdTheAnswerFrom(PAYMENTS, () -> button("Send ₱200.00").click());
		button("Log out").click();
		assertThat(heading("Log in")).isVisible();

		answer.run();
		logInAs("Hasty Leaver");

		assertThat(balance()).hasText("₱300.00");
		assertThat(button("Try again")).hasCount(0);
	}

	/** Left behind by another version of the page, or changed by something else. */
	@ParameterizedTest
	@ValueSource(strings = { "{", "null", "[]", "{'kind':'toString'}", "{'kind':'transfer','key':KEY,'name':'Fr','sentAt':1}",
			"{'kind':'transfer','key':KEY,'name':'Fr','sentAt':1,'body':{IDS,'amount':'much','note':''}}",
			"{'kind':'transfer','key':KEY,'name':'Fr','sentAt':1e99,'body':{IDS,'amount':'5','note':''}}",
			"{'kind':'transfer','key':KEY,'sentAt':1,'body':{IDS,'amount':'5','note':''}}",
			"{'kind':'transfer','key':'','name':'Fr','sentAt':1,'body':{IDS,'amount':'5','note':''}}" })
	void unreadableMemoryOfAPaymentIsIgnored(String stored) {
		String json = stored.replace("KEY", "'" + "0123456789abcdef".repeat(2) + "'")
			.replace("IDS", "'fromAccountId':'1','toAccountId':'2'")
			.replace('\'', '"');
		String person = "Odd Memory " + Integer.toHexString(stored.hashCode());
		this.wallet.openAccountWith(person, "500.00");
		this.page.evaluate("([name, value]) => sessionStorage.setItem(name, value)",
				List.of("wallet.unfinished." + this.wallet.userId(person), json));

		logInAs(person);

		assertThat(balance()).hasText("₱500.00");
		assertThat(button("Send money")).isVisible();
		assertThat(this.page.evaluate("Object.keys(sessionStorage).filter((name) => name.includes('unfinished'))"))
			.isEqualTo(List.of());
	}

	@Test
	void aPaymentCanBeMadeWhenTheMemoryOfTheBrowserIsFull() {
		UUID account = this.wallet.openAccountWith("Full Memory", "500.00");
		this.wallet.openAccount("Friend");
		loseTheFirstReplyTo(PAYMENTS);
		logInAs("Full Memory");
		button("Send money").click();
		enterPayment("Friend", "200");
		this.page.evaluate("() => { Storage.prototype.setItem = () => { throw new DOMException('', 'QuotaExceededError'); }; }");
		button("Send ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		button("Try again").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void anUnfinishedCashInIsShownAgainToTheAgent() {
		UUID account = this.wallet.openAccount("Counter Leaver");
		List<String> sent = new ArrayList<>();
		loseTheFirstReplyTo("**/api/cash-ins", sent);
		cashInAsNewAgent("Leaving Agent", 0);
		assertThat(heading("Counter")).isVisible();
		enterPayment("Counter Leaver", "300");
		button("Cash in ₱300.00").click();
		assertThat(button("Try again")).isVisible();
		button("Close").click();
		assertThat(heading("Check your last cash-in")).isFocused();
		assertThat(entries()).hasCount(1);
		button("Log out").click();

		logInAs("Leaving Agent");

		assertThat(heading("Check your last cash-in")).isFocused();
		assertThat(this.page.locator(".slip")).containsText("Co••• L.");
		button("Cash out").click();
		assertThat(button("Cash in")).hasAttribute("aria-pressed", "true");
		button("Try again").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(sent).hasSize(2);
		assertThat(sent.getFirst()).isEqualTo(sent.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
		button("Done").click();
		assertThat(field("Mobile number")).isVisible();
		assertNothingIsUnfinishedAfterAReload("Counter");
	}

	@Test
	void anUnfinishedRequestIsShownAgain() {
		this.wallet.openAccount("Ask Leaver");
		this.wallet.openAccount("Asked Twice");
		List<String> sent = new ArrayList<>();
		loseTheFirstReplyTo(REQUESTS, sent);
		logInAs("Ask Leaver");
		button("Ask for money").click();
		askForMoney("Asked Twice", "1,050", "Merienda");
		assertThat(button("Try again")).isVisible();
		button("Close").click();
		assertThat(heading("Check your last request for money")).isFocused();
		assertThat(requests()).hasCount(1);
		button("Log out").click();

		logInAs("Ask Leaver");

		assertThat(heading("Check your last request for money")).isFocused();
		assertThat(this.page.locator(".slip")).containsText(local(this.wallet.mobileNumberOf("Asked Twice")));
		assertThat(this.page.locator(".slip")).containsText("₱1,050.00");
		button("Try again").click();
		assertThat(this.page.getByText("You asked As••• T. for ₱1,050.00.")).isVisible();
		assertThat(sent).hasSize(2);
		assertThat(sent.getFirst()).isEqualTo(sent.getLast());
		button("Done").click();
		assertThat(requests()).hasCount(1);
		assertNothingIsUnfinishedAfterAReload("Ask Leaver");
	}

	@Test
	void anUnfinishedRequestThatWasCancelledIsNotCalledSent() {
		this.wallet.openAccount("Ask Canceller");
		this.wallet.openAccount("Asked Never");
		loseTheFirstReplyTo(REQUESTS);
		logInAs("Ask Canceller");
		button("Ask for money").click();
		askForMoney("Asked Never", "50", "");
		assertThat(button("Try again")).isVisible();
		button("Close").click();
		assertThat(heading("Check your last request for money")).isFocused();
		requests().first().getByText("Cancel").click();
		assertThat(requests()).hasCount(0);

		button("Try again").click();

		assertThat(heading("This request is closed")).isFocused();
		assertThat(this.page.locator(".slip")).containsText("You asked As••• N. for ₱50.00.");
		assertThat(this.page.locator(".slip")).containsText("You cancelled it");
		assertThat(heading("Your request is sent")).hasCount(0);
	}

	/** The page can't try again, because it does not keep the code. */
	@Test
	void anUnfinishedCashOutIsMentionedWithoutItsCode() {
		UUID account = this.wallet.openAccountWith("Cash Forgetter", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Cash Forgetter", account, "400.00"), "$.code");
		AtomicInteger requests = new AtomicInteger();
		this.page.route("**/api/cash-outs", (route) -> {
			if (requests.incrementAndGet() == 1) {
				route.fetch();
				route.abort();
			}
			else {
				route.fulfill(new Route.FulfillOptions().setStatus(429)
					.setHeaders(Map.of("Retry-After", "900"))
					.setContentType("application/problem+json")
					.setBody("{\"title\":\"Too many attempts\"}"));
			}
		});
		cashInAsNewAgent("Waiting Agent", 0);
		assertThat(heading("Counter")).isVisible();
		enterCode("Cash Forgetter", code);
		assertThat(button("Try again")).isVisible();
		button("Try again").click();
		assertThat(this.page.locator(".desk").getByRole(AriaRole.ALERT)).containsText("Try again in 15 minutes.");
		button("Log out").click();
		String stored = (String) this.page.evaluate("JSON.stringify(sessionStorage)");
		assertThat(stored).contains("wallet.unfinished.")
			.doesNotContain("\"" + code, code + "\"", this.wallet.mobileNumberOf("Cash Forgetter").substring(3), "code");

		logInAs("Waiting Agent");

		assertThat(heading("Check your last cash-out")).isFocused();
		assertThat(this.page.locator(".desk").getByRole(AriaRole.ALERT)).containsText("may or may not have gone through");
		assertThat(button("Cash out")).hasAttribute("aria-pressed", "true");
		assertThat(entries().first()).containsText("−400.00");
		button("Cash in").click();
		assertThat(heading("Check your last cash-out")).isFocused();
		button("I have checked").click();
		assertThat(heading("Cash out for a customer")).isFocused();
		this.page.reload();
		assertThat(heading("Counter")).isFocused();
		assertThat(heading("Check your last cash-out")).hasCount(0);
	}

	/** The receipt says that cash is due, and nobody saw it. */
	@Test
	void aCashOutThatIsAnsweredAfterLoggingOutIsMentioned() {
		UUID account = this.wallet.openAccountWith("Cash Waiter", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Cash Waiter", account, "400.00"), "$.code");
		cashInAsNewAgent("Hasty Agent", 0);
		assertThat(heading("Counter")).isVisible();
		Runnable answer = holdTheAnswerFrom("**/api/cash-outs", () -> enterCode("Cash Waiter", code));
		button("Log out").click();
		assertThat(heading("Log in")).isVisible();
		answer.run();

		logInAs("Hasty Agent");

		assertThat(heading("Check your last cash-out")).isFocused();
		assertThat(entries().first()).containsText("−400.00");
	}

	@Test
	void aCashOutWithAKnownResultIsNotMentionedAgain() {
		UUID account = this.wallet.openAccountWith("Cash Settled", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Cash Settled", account, "400.00"), "$.code");
		cashInAsNewAgent("Settled Agent", 0);
		assertThat(heading("Counter")).isVisible();
		enterCode("Cash Settled", code.equals("000000") ? "000001" : "000000");
		assertThat(this.page.locator(".desk").getByRole(AriaRole.ALERT)).containsText("Don’t pay out any cash");
		this.page.reload();
		assertThat(heading("Counter")).isFocused();
		assertThat(heading("Check your last cash-out")).hasCount(0);

		enterCode("Cash Settled", code);
		assertThat(this.page.getByText("Give ₱400.00 to Ca••• S.")).isVisible();

		this.page.reload();
		assertThat(heading("Counter")).isFocused();
		assertThat(heading("Check your last cash-out")).hasCount(0);
	}

	@ParameterizedTest
	@CsvSource({ "195, 400, 16", "390, 800, 32", "320, 640, 32" })
	void anUnfinishedPaymentFitsASmallPhone(int width, int height, int fontSize) {
		String person = "Small Unfinished " + width;
		this.wallet.openAccountWith(person, "1234567.89");
		this.wallet.openAccount("Friend");
		this.page.setViewportSize(width, height);
		this.page.evaluate("(size) => { document.documentElement.style.fontSize = `${size}px`; }", fontSize);
		this.page.route(PAYMENTS, Route::abort);
		logInAs(person);
		button("Send money").click();
		field("Note (optional)").fill("x".repeat(100));
		enterPayment("Friend", "12345");
		button("Send ₱12,345.00").click();
		button("Close").click();

		assertThat(heading("Check your last payment")).isFocused();
		assertThat(heading("Check your last payment")).isInViewport();
		assertIsReadable(this.page.locator(".slip-amount"), fontSize);
		assertFitsTheWidth(width);
	}

	@Test
	void aServerErrorIsAlsoTreatedAsAnUnknownResult() {
		this.wallet.openAccountWith("Server Error", "500.00");
		this.wallet.openAccount("Friend");
		this.page.route(PAYMENTS, (route) -> route.fulfill(new Route.FulfillOptions().setStatus(502)));
		logInAs("Server Error");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
	}

	/** For example the login page of a hotel network, or the error page of a proxy. */
	@ParameterizedTest
	@CsvSource({ "Hotel Guest, 200, <h1>Welcome</h1>", "Empty Guest, 200, ''", "Blocked Guest, 403, <h1>Blocked</h1>",
			"Waiting Guest, 504, <h1>Timeout</h1>" })
	void anAnswerFromSomethingElseThanTheServerIsAlsoAnUnknownResult(String person, int status, String body) {
		UUID account = this.wallet.openAccountWith(person, "500.00");
		this.wallet.openAccount("Friend");
		List<String> keys = new ArrayList<>();
		this.page.route(PAYMENTS, (route) -> {
			keys.add(route.request().headers().get("idempotency-key"));
			if (keys.size() == 1) {
				route.fetch();
				route.fulfill(
						new Route.FulfillOptions().setStatus(status).setContentType("text/html").setBody(body));
			}
			else {
				route.resume();
			}
		});
		logInAs(person);
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		button("Try again").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(keys).hasSize(2);
		assertThat(keys.getFirst()).isEqualTo(keys.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void aCustomerAsksAFriendForMoney() {
		this.wallet.openAccount("Web Asker");
		this.wallet.openAccount("Web Friend");
		logInAs("Web Asker");
		assertThat(heading("Requests")).isHidden();
		button("Ask for money").click();
		askForMoney("Web Friend", "120.50", "Para sa <b>merienda</b>");
		assertThat(this.page.getByText("You asked We••• F. for ₱120.50.")).isVisible();
		assertThat(requests()).hasCount(1);
		button("Done").click();
		assertThat(requests().first()).containsText("You asked We••• F. for ₱120.50");
		assertThat(requests().first()).containsText("Open until");
		button("Log out").click();

		logInAs("Web Friend");
		assertThat(requests()).hasCount(1);
		assertThat(requests().first()).containsText("We••• A. asks for ₱120.50");
		assertThat(requests().first()).containsText("Para sa <b>merienda</b>");
	}

	@Test
	void aRequestWithALostReplyIsSentOnce() {
		this.wallet.openAccount("Ask Retry");
		this.wallet.openAccount("Asked Once");
		loseTheFirstReplyTo(REQUESTS);
		logInAs("Ask Retry");
		button("Ask for money").click();
		askForMoney("Asked Once", "50", "");

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		assertThat(field("Amount")).not().isEditable();
		button("Try again").click();

		button("Done").click();
		assertThat(requests()).hasCount(1);
	}

	@Test
	void aCustomerPaysARequest() {
		UUID account = this.wallet.openAccountWith("Web Payer", "500.00");
		UUID asker = this.wallet.openAccount("Web Lender");
		this.wallet.askForMoney(WalletApi.newKey(), asker, "Web Payer", "120.50", "Para sa <b>merienda</b>");
		logInAs("Web Payer");

		button("Pay ₱120.50 to We••• L.").click();
		assertThat(heading("Pay this request?")).isVisible();
		assertThat(this.page.locator(".desk")).containsText("Para sa <b>merienda</b>");
		button("Pay ₱120.50").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(balance()).hasText("₱379.50");
		assertThat(heading("Requests")).isHidden();
		assertThat(entries().first()).containsText("Sent to We••• L.");
		assertThat(this.wallet.balanceOf(account)).isEqualTo("379.50");
		button("Done").click();
		button("Log out").click();
		logInAs("Web Lender");
		assertThat(requests().first()).containsText("Paid");
		assertThat(balance()).hasText("₱120.50");
	}

	@Test
	void payingARequestWithALostReplyPaysOnce() {
		UUID account = this.wallet.openAccountWith("Pay Retry", "500.00");
		UUID asker = this.wallet.openAccount("Pay Lender");
		this.wallet.askForMoney(WalletApi.newKey(), asker, "Pay Retry", "200.00", "");
		loseTheFirstReplyTo(REQUESTS + "/*/payment");
		logInAs("Pay Retry");
		button("Pay ₱200.00 to Pa••• L.").click();
		button("Pay ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		button("Try again").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
	}

	@Test
	void aRequestThatWasCancelledInTheMeantimeIsNotPaid() {
		UUID account = this.wallet.openAccountWith("Pay Late", "500.00");
		UUID asker = this.wallet.openAccount("Pay Regret");
		String request = WalletApi.read(
				this.wallet.askForMoney(WalletApi.newKey(), asker, "Pay Late", "200.00", ""), "$.id");
		logInAs("Pay Late");
		button("Pay ₱200.00 to Pa••• R.").click();
		this.wallet.deleteWithToken(this.wallet.tokenOf("Pay Regret"), "/api/money-requests/" + request);

		button("Pay ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("already paid, declined or cancelled");
		button("Not now").click();
		assertThat(heading("Requests")).isHidden();
		assertThat(this.wallet.balanceOf(account)).isEqualTo("500.00");
	}

	@Test
	void saysWhenTheBalanceIsTooLowForARequest() {
		this.wallet.openAccountWith("Pay Broke", "199.99");
		UUID asker = this.wallet.openAccount("Pay Hopeful");
		this.wallet.askForMoney(WalletApi.newKey(), asker, "Pay Broke", "200.00", "");
		logInAs("Pay Broke");
		button("Pay ₱200.00 to Pa••• H.").click();

		button("Pay ₱200.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("Your balance is too low to pay this request.");
	}

	@Test
	void aCustomerDeclinesARequest() {
		this.wallet.openAccountWith("Web Decliner", "500.00");
		UUID asker = this.wallet.openAccount("Web Hopeful");
		this.wallet.askForMoney(WalletApi.newKey(), asker, "Web Decliner", "75.00", "Para sa <b>merienda</b>");
		logInAs("Web Decliner");

		button("Decline to pay ₱75.00 to We••• H.").click();
		assertThat(heading("Decline this request?")).isFocused();
		assertThat(this.page.locator(".desk")).containsText("Para sa <b>merienda</b>");
		button("Not now").click();
		assertThat(button("Send money")).isFocused();
		assertThat(requests()).hasCount(1);
		button("Decline to pay ₱75.00 to We••• H.").click();
		button("Decline").click();

		assertThat(heading("Requests")).isHidden();
		assertThat(button("Send money")).isFocused();
		assertThat(this.page.locator(".confirmation")).hasRole(AriaRole.STATUS);
		assertThat(this.page.locator(".confirmation")).hasText("You declined to pay ₱75.00 to We••• H.");
		button("Statement").click();
		assertThat(this.page.locator(".confirmation")).isEmpty();
		button("Log out").click();
		logInAs("Web Hopeful");
		assertThat(requests().first()).containsText("Declined");
	}

	@Test
	void decliningWithALostReplyCanBeTriedAgain() {
		this.wallet.openAccount("Web Doubter");
		this.wallet.askForMoney(WalletApi.newKey(), this.wallet.openAccount("Web Waiter"), "Web Doubter", "75.00", "");
		loseTheFirstReplyTo(REQUESTS + "/*/decline");
		logInAs("Web Doubter");
		button("Decline to pay ₱75.00 to We••• W.").click();
		button("Decline").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("The server did not answer");
		assertThat(this.page.locator(".confirmation")).isEmpty();
		button("Try again").click();

		assertThat(this.page.locator(".confirmation")).hasText("You declined to pay ₱75.00 to We••• W.");
		assertThat(heading("Requests")).isHidden();
	}

	@Test
	void aRequestThatWasCancelledInTheMeantimeIsNotDeclined() {
		this.wallet.openAccount("Web Tardy");
		UUID asker = this.wallet.openAccount("Web Fickle");
		String request = WalletApi.read(
				this.wallet.askForMoney(WalletApi.newKey(), asker, "Web Tardy", "75.00", ""), "$.id");
		logInAs("Web Tardy");
		button("Decline to pay ₱75.00 to We••• F.").click();
		this.wallet.deleteWithToken(this.wallet.tokenOf("Web Fickle"), "/api/money-requests/" + request);

		button("Decline").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("already paid, declined or cancelled");
		button("Not now").click();
		assertThat(heading("Requests")).isHidden();
		assertThat(this.page.locator(".confirmation")).isEmpty();
	}

	@Test
	void aCustomerBlocksSomeoneWhoKeepsAsking() {
		this.wallet.openAccount("Web Blocker");
		UUID pest = this.wallet.openAccount("Web Pest");
		this.wallet.askForMoney(WalletApi.newKey(), pest, "Web Blocker", "75.00", "");
		this.wallet.askForMoney(WalletApi.newKey(), pest, "Web Blocker", "80.00", "");
		logInAs("Web Blocker");

		button("Block We••• P.").first().click();
		assertThat(heading("Block We••• P.?")).isVisible();
		button("Not now").click();
		assertThat(requests()).hasCount(2);
		button("Block We••• P.").first().click();
		button("Block").click();

		assertThat(heading("Requests")).isHidden();
		assertThat(button("Send money")).isFocused();
		this.wallet.askForMoney(WalletApi.newKey(), pest, "Web Blocker", "90.00", "");
		button("Refresh").click();
		button("Log out").click();
		logInAs("Web Pest");
		assertThat(requests()).hasCount(3);
		assertThat(requests().first()).containsText("Open until");
		assertThat(requests().last()).containsText("Declined");
	}

	@Test
	void aBlockWithALostReplyCanBeTriedAgain() {
		this.wallet.openAccount("Web Unsure");
		UUID pest = this.wallet.openAccount("Web Nagger");
		this.wallet.askForMoney(WalletApi.newKey(), pest, "Web Unsure", "75.00", "");
		loseTheFirstReplyTo(REQUESTS + "/*/block");
		logInAs("Web Unsure");
		button("Block We••• N.").click();
		button("Block").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("The server did not answer");
		button("Try again").click();

		assertThat(heading("Requests")).isHidden();
		assertThat(button("Send money")).isFocused();
	}

	@Test
	void aCustomerUnblocksSomeone() {
		this.wallet.openAccount("Web Forgiver");
		block("Web Forgiver", "Web Sorry");
		block("Web Forgiver", "Web Pushy");
		logInAs("Web Forgiver");
		button("Security").click();
		assertThat(blockedPeople()).hasCount(2);
		assertThat(blockedPeople().first()).containsText("We••• P.");
		assertThat(blockedPeople().first()).containsText("Since ");

		button("Unblock We••• S.").press("Enter");
		assertThat(blockedPeople()).hasCount(1);
		assertThat(heading("People you blocked")).isFocused();
		button("Unblock We••• P.").press("Enter");
		assertThat(heading("People you blocked")).isHidden();
		assertThat(heading("Where you are logged in")).isFocused();

		this.wallet.askForMoney(WalletApi.newKey(), this.wallet.openAccount("Web Sorry"), "Web Forgiver", "5.00", "");
		button("Back to wallet").click();
		assertThat(requests()).hasCount(1);
	}

	@Test
	void aLostReplyDoesNotHideThatSomeoneIsUnblocked() {
		this.wallet.openAccount("Web Lucky");
		block("Web Lucky", "Web Pardoned");
		logInAs("Web Lucky");
		button("Security").click();
		this.page.route("**/api/blocked-people/*", (route) -> {
			route.fetch();
			route.abort();
		});

		button("Unblock We••• P.").click();

		assertThat(heading("People you blocked")).isHidden();
		assertThat(this.page.getByRole(AriaRole.ALERT)).isHidden();
	}

	@Test
	void saysWhenSomeoneMayStillBeBlocked() {
		this.wallet.openAccount("Web Unlucky");
		block("Web Unlucky", "Web Stuck");
		logInAs("Web Unlucky");
		button("Security").click();
		this.page.route("**/api/blocked-people/*", Route::abort);

		button("Unblock We••• S.").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("We••• S. is still blocked. Try again.");
		assertThat(blockedPeople()).hasCount(1);
	}

	@Test
	void aCustomerCancelsTheirRequest() {
		this.wallet.openAccount("Web Bothered");
		UUID asker = this.wallet.openAccount("Web Regret");
		this.wallet.askForMoney(WalletApi.newKey(), asker, "Web Bothered", "75.00", "");
		logInAs("Web Regret");

		button("Cancel your request for ₱75.00 to We••• B.").click();

		assertThat(heading("Requests")).isHidden();
		button("Log out").click();
		logInAs("Web Bothered");
		assertThat(balance()).isVisible();
		assertThat(heading("Requests")).isHidden();
	}

	@Test
	void theKeyboardFocusStaysNearARequestThatIsGone() {
		UUID account = this.wallet.openAccount("Key Decliner");
		UUID friend = this.wallet.openAccount("Key Friend");
		this.wallet.askForMoney(WalletApi.newKey(), friend, "Key Decliner", "75.00", "");
		this.wallet.askForMoney(WalletApi.newKey(), account, "Key Friend", "20.00", "");
		logInAs("Key Decliner");

		button("Decline to pay ₱75.00 to Ke••• F.").press("Enter");
		button("Decline").press("Enter");
		assertThat(requests()).hasCount(1);
		assertThat(button("Send money")).isFocused();

		button("Cancel your request for ₱20.00 to Ke••• F.").press("Enter");
		assertThat(heading("Requests")).isHidden();
		assertThat(heading("Entries")).isFocused();
	}

	@Test
	void aRefreshOfTheRequestsLeavesTheKeyboardFocusElsewhere() {
		UUID friend = this.wallet.openAccount("Key Asker");
		UUID account = this.wallet.openAccount("Key Reader");
		this.wallet.askForMoney(WalletApi.newKey(), account, "Key Asker", "75.00", "");
		logInAs("Key Reader");
		Runnable answer = holdTheAnswerFrom(REQUESTS + "/*",
				() -> button("Cancel your request for ₱75.00 to Ke••• A.").press("Enter"));

		button("Statement").focus();
		answer.run();
		assertThat(heading("Requests")).isHidden();
		assertThat(button("Statement")).isFocused();

		this.wallet.askForMoney(WalletApi.newKey(), friend, "Key Reader", "80.00", "");
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		assertThat(requests()).hasCount(1);
		assertThat(button("Statement")).isFocused();
	}

	@Test
	void aRequestThatWasPaidInTheMeantimeCannotBeCancelled() {
		UUID payer = this.wallet.openAccountWith("Web Prompt", "500.00");
		UUID asker = this.wallet.openAccount("Web Slow");
		String request = WalletApi.read(
				this.wallet.askForMoney(WalletApi.newKey(), asker, "Web Prompt", "75.00", ""), "$.id");
		logInAs("Web Slow");
		assertThat(requests()).hasCount(1);
		this.wallet.payRequest(WalletApi.newKey(), request, payer);

		button("Cancel your request for ₱75.00 to We••• P.").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("already paid");
		assertThat(requests().first()).containsText("Paid");
		assertThat(balance()).hasText("₱75.00");
	}

	@Test
	void requestsFitASmallPhone() {
		UUID account = this.wallet.openAccount("Maximiliana Dela-Cruz");
		UUID friend = this.wallet.openAccount("Bartholomew Villanueva");
		String longWord = "x".repeat(100);
		this.wallet.askForMoney(WalletApi.newKey(), account, "Bartholomew Villanueva", "9999999999.99", longWord);
		this.wallet.askForMoney(WalletApi.newKey(), friend, "Maximiliana Dela-Cruz", "9999999999.99", longWord);
		this.page.setViewportSize(320, 640);
		logInAs("Maximiliana Dela-Cruz");
		assertThat(requests()).hasCount(2);

		assertThat(this.page.evaluate("document.documentElement.scrollWidth")).isEqualTo(320);
	}

	@Test
	void explainsWhatIsWrongWithARequest() {
		this.wallet.openAccount("Ask Careless");
		logInAs("Ask Careless");
		button("Ask for money").click();
		Locator number = field("Mobile number");

		number.fill("12345");
		sendRequest().click();
		assertThat(number).hasAccessibleDescription("Enter an 11-digit number that starts with 09.");
		assertThat(field("Amount")).hasAccessibleDescription("Enter an amount like 250 or 250.50.");

		askForMoney("Ask Careless", "5", "");
		assertThat(number).hasAccessibleDescription("This is your own number.");

		number.fill(local(WalletApi.newMobileNumber()));
		sendRequest().click();
		assertThat(number).hasAccessibleDescription("No wallet uses this number. Check that it is correct.");
	}

	@Test
	void saysWhenTheSamePersonCanBeAskedAgain() {
		UUID account = this.wallet.openAccount("Ask Pusher");
		this.wallet.openAccount("Asked Often");
		for (int i = 0; i < 5; i++) {
			this.wallet.askForMoney(WalletApi.newKey(), account, "Asked Often", "1.00", "");
		}
		logInAs("Ask Pusher");
		button("Ask for money").click();

		askForMoney("Asked Often", "1", "");

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("Too many attempts. Try again in 24 hours.");
	}

	@Test
	void aRecentRecipientFillsInTheNumber() {
		UUID account = this.wallet.openAccountWith("Regular Payer", "100.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Landlord"), "10.00");
		logInAs("Regular Payer");
		button("Send money").click();

		button("La••• " + local(this.wallet.mobileNumberOf("Landlord"))).click();

		assertThat(field("Mobile number")).hasValue(local(this.wallet.mobileNumberOf("Landlord")));
		assertThat(this.page.getByLabel("Amount")).isFocused();
	}

	@Test
	void aRecentRecipientCanBeAskedForMoney() {
		UUID account = this.wallet.openAccountWith("Regular Asker", "100.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Housemate"), "10.00");
		logInAs("Regular Asker");
		button("Ask for money").click();

		recentRecipient("Ho•••", "Housemate").click();

		assertThat(field("Mobile number")).hasValue(local(this.wallet.mobileNumberOf("Housemate")));
		assertThat(field("Amount")).isFocused();
		field("Amount").fill("25");
		sendRequest().click();
		assertThat(this.page.getByText("You asked Ho••• for ₱25.00.")).isVisible();
	}

	/** The list would push the amount away, and a tap meant for it could choose another person. */
	@ParameterizedTest
	@ValueSource(strings = { "Ask for money", "Send money" })
	void recentRecipientsThatArriveWhileTypingAreNotShown(String form) {
		String person = "Late List " + form.substring(0, 3);
		UUID account = this.wallet.openAccountWith(person, "100.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Housemate"), "10.00");
		logInAs(person);
		Runnable answer = holdTheAnswerFrom("**/api/recent-recipients", () -> button(form).click());
		field("Mobile number").fill("0917");

		answer.run();

		assertThat(this.page.locator(".recent")).isHidden();
		assertThat(field("Mobile number")).hasValue("0917");
	}

	/** The server may have the first request, so "try again" must send the same one. */
	@Test
	void aRecentRecipientDoesNotChangeARequestWithAnUnknownResult() {
		String person = "Early List";
		UUID account = this.wallet.openAccountWith(person, "100.00");
		this.wallet.openAccount("Asked First");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Housemate"), "10.00");
		loseTheFirstReplyTo(REQUESTS);
		logInAs(person);
		button("Ask for money").click();
		assertThat(recentRecipient("Ho•••", "Housemate")).isVisible();
		askForMoney("Asked First", "50", "");
		assertThat(button("Try again")).isVisible();

		recentRecipient("Ho•••", "Housemate").click();

		assertThat(field("Mobile number")).hasValue(local(this.wallet.mobileNumberOf("Asked First")));
		button("Try again").click();
		assertThat(this.page.getByText("You asked As••• F. for ₱50.00.")).isVisible();
		button("Done").click();
		assertThat(requests()).hasCount(1);
		assertThat(requests().first()).containsText("You asked As••• F. for ₱50.00");
	}

	@Test
	void withoutRecentRecipientsTheAskFormStillWorks() {
		this.wallet.openAccount("Lonely Asker");
		this.wallet.openAccount("Quiet Friend");
		this.page.route("**/api/recent-recipients", Route::abort);
		logInAs("Lonely Asker");
		button("Ask for money").click();

		assertThat(this.page.locator(".recent")).isHidden();
		assertThat(this.page.getByRole(AriaRole.ALERT)).isHidden();
		askForMoney("Quiet Friend", "5", "");

		assertThat(this.page.getByText("You asked Qu••• F. for ₱5.00.")).isVisible();
	}

	@Test
	void refusesToSendMoreThanTheBalance() {
		this.wallet.openAccountWith("Low Balance", "100.00");
		this.wallet.openAccount("Friend");
		logInAs("Low Balance");
		button("Send money").click();

		enterPayment("Friend", "100.01");

		assertThat(this.page.getByLabel("Amount")).hasAccessibleDescription("You have ₱100.00. Enter a smaller amount.");
		assertThat(this.page.getByLabel("Amount")).isFocused();
	}

	@Test
	void showsTheDailyLimitBeforeSending() {
		UUID account = this.wallet.openAccountWith("Big Sender", "70000.00");
		UUID friend = this.wallet.openAccount("Friend");
		this.wallet.transfer(WalletApi.newKey(), account, friend, "20000.00");
		logInAs("Big Sender");
		button("Send money").click();
		assertThat(this.page.getByText("You can send up to ₱30,000.00 more today.")).isVisible();

		enterPayment("Friend", "30000.01");

		assertThat(this.page.getByLabel("Amount"))
			.hasAccessibleDescription(Pattern.compile("This is above your daily limit\\."));
		assertThat(this.page.getByLabel("Amount")).isFocused();
	}

	@ParameterizedTest
	@CsvSource({ "Empty Sender, , Your wallet is empty. Add money at a cash-in counter first.",
			"'Small Sender', 1005.00, 'You have ₱1,005.00 to send.'" })
	void showsTheBalanceBeforeSendingIfItIsBelowTheDailyLimit(String person, String balance, String sentence) {
		UUID account = this.wallet.openAccount(person);
		if (balance != null) {
			this.wallet.cashIn(WalletApi.newKey(), account, balance);
		}
		logInAs(person);

		button("Send money").click();

		assertThat(this.page.locator(".payment-limit")).hasText(sentence);
	}

	/** Adding money would not help before midnight. */
	@Test
	void saysThatTheDailyLimitIsReachedEvenIfTheWalletIsEmptyToo() {
		UUID account = this.wallet.openAccountWith("Spent Sender", "50000.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Friend"), "50000.00");
		logInAs("Spent Sender");

		button("Send money").click();

		assertThat(this.page.locator(".payment-limit"))
			.hasText("You have reached your daily limit. You can send money again after midnight.");
	}

	@Test
	void theLimitIsShownEvenIfTheBalanceCannotBeLoaded() {
		this.wallet.openAccountWith("Half Answer", "100.00");
		logInAs("Half Answer");
		assertThat(balance()).hasText("₱100.00");
		this.page.route("**/api/accounts/*", Route::abort);

		button("Send money").click();

		assertThat(this.page.getByText("You have ₱100.00 to send.")).isVisible();
	}

	@Test
	void theBalanceInTheFormChangesWithTheWallet() {
		UUID account = this.wallet.openAccount("Topped Up");
		logInAs("Topped Up");
		button("Send money").click();
		assertThat(this.page.getByText("Your wallet is empty.")).isVisible();
		this.wallet.cashIn(WalletApi.newKey(), account, "500.00");

		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");

		assertThat(this.page.getByText("You have ₱500.00 to send.")).isVisible();
		assertThat(this.page.getByText("Your wallet is empty.")).hasCount(0);
	}

	@Test
	void aSlowOldBalanceDoesNotReplaceTheNewOne() {
		UUID account = this.wallet.openAccountWith("Slow Balance", "1000.00");
		logInAs("Slow Balance");
		assertThat(balance()).hasText("₱1,000.00");
		Runnable answer = holdTheAnswerFrom("**/api/accounts/*", () -> button("Send money").click());
		this.wallet.cashIn(WalletApi.newKey(), account, "5.00");
		button("Refresh").click();
		assertThat(balance()).hasText("₱1,005.00");

		answer.run();

		assertThat(balance()).hasText("₱1,005.00");
	}

	@Test
	void showsWhenTheBalanceWasSpentSomewhereElse() {
		UUID account = this.wallet.openAccountWith("Two Phones", "100.00");
		UUID friend = this.wallet.openAccount("Friend");
		logInAs("Two Phones");
		button("Send money").click();
		enterPayment("Friend", "80");
		assertThat(button("Send ₱80.00")).isVisible();
		this.wallet.transfer(WalletApi.newKey(), account, friend, "50.00");

		button("Send ₱80.00").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Your balance is too low");
	}

	@Test
	void explainsWhatIsWrongWithTheRecipientOrAmount() {
		this.wallet.openAccountWith("Careless", "100.00");
		logInAs("Careless");
		button("Send money").click();
		Locator number = field("Mobile number");
		Locator amount = this.page.getByLabel("Amount");

		number.fill("12345");
		amount.fill("1.234");
		button("Continue").click();
		assertThat(number).hasAccessibleDescription("Enter an 11-digit number that starts with 09.");
		assertThat(amount).hasAccessibleDescription("Enter an amount like 250 or 250.50.");

		number.fill(local(this.wallet.mobileNumberOf("Careless")));
		amount.fill("0");
		button("Continue").click();
		assertThat(number).hasAccessibleDescription("This is your own number.");
		assertThat(amount).hasAccessibleDescription("Enter an amount like 250 or 250.50.");

		number.fill(local(WalletApi.newMobileNumber()));
		amount.fill("5");
		button("Continue").click();
		assertThat(number).hasAccessibleDescription("No wallet uses this number. Check that it is correct.");
	}

	/** The focus is already in the field, so moving it there again says nothing. */
	@Test
	void screenReadersHearWhatIsWrongWithTheFieldTheyAreIn() {
		this.wallet.openAccountWith("Listener", "100.00");
		logInAs("Listener");
		button("Cash out").click();

		field("Amount").fill("1.234");
		field("Amount").press("Enter");

		assertThat(field("Amount")).isFocused();
		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("Enter an amount like 250 or 250.50.");
	}

	@Test
	void explainsAFailedLoginAndATakenNumber() {
		logIn(this.wallet.mobileNumberOf("Forgetful"), "not-the-password");
		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("The mobile number or password is incorrect.");

		button("Create an account").click();
		this.page.getByLabel("Full name").fill("Someone Else");
		field("Mobile number").fill(local(this.wallet.mobileNumberOf("Forgetful")));
		password().fill(WalletApi.PASSWORD);
		button("Create account").click();
		assertThat(field("Mobile number"))
			.hasAccessibleDescription("This number already has an account. Log in instead.");
	}

	@Test
	void aTypedPasswordCanBeShown() {
		password().fill("correct-horse");
		assertThat(password()).hasAttribute("type", "password");

		button("Show password").click();

		assertThat(password()).hasAttribute("type", "text");
		assertThat(password()).hasValue("correct-horse");
		// People who speak to their computer say what they see, so the name has to start with that.
		assertThat(button("Hide password")).hasText("Hide");
		assertThat(button("Hide password")).not().hasAttribute("aria-pressed", Pattern.compile(".*"));

		button("Hide password").click();

		assertThat(password()).hasAttribute("type", "password");
		assertThat(button("Show password")).hasText("Show");
	}

	@Test
	void saysHowLongToWaitAfterTooManyWrongPasswords() {
		useUpTheAttemptsOfStrangers("Locked Out");

		logInAs("Locked Out");

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("Too many attempts. Try again in 15 minutes.");
	}

	@Test
	void strangersCannotLockOutPeopleWhoLoggedInOnThisDeviceBefore() {
		this.wallet.openAccount("Shared Ana");
		this.wallet.openAccount("Shared Ben");
		for (String person : List.of("Shared Ana", "Shared Ben")) {
			logInAs(person);
			assertThat(heading(person)).isVisible();
			button("Log out").click();
			useUpTheAttemptsOfStrangers(person);
		}

		for (String person : List.of("Shared Ana", "Shared Ben")) {
			logInAs(person);
			assertThat(heading(person)).isVisible();
			button("Log out").click();
		}
	}

	@Test
	void aSharedComputerDoesNotSayWhoLoggedInBefore() {
		this.wallet.openAccount("Cafe Visitor");
		logInAs("Cafe Visitor");
		assertThat(heading("Cafe Visitor")).isVisible();
		button("Log out").click();
		assertThat(heading("Log in")).isVisible();

		String stored = (String) this.page.evaluate("JSON.stringify(localStorage) + JSON.stringify(sessionStorage)");

		assertThat(stored).contains("wallet.deviceTokens")
			.doesNotContain("Cafe", this.wallet.userId("Cafe Visitor").toString(),
					this.wallet.mobileNumberOf("Cafe Visitor").substring(3));
	}

	@Test
	void stayingLoggedInSurvivesAReloadUntilLogout() {
		this.wallet.openAccount("Reloader");
		logInAs("Reloader");
		assertThat(heading("Reloader")).isVisible();

		this.page.reload();
		assertThat(heading("Reloader")).isVisible();

		String token = (String) this.page.evaluate("sessionStorage.getItem('wallet.accessToken')");
		this.page.waitForResponse("**/api/logout", () -> button("Log out").click());
		this.page.reload();
		assertThat(heading("Log in")).isVisible();
		assertThat(this.wallet.getWithToken(token, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aCustomerChangesTheirPassword() {
		this.wallet.openAccount("Careful");
		logInAs("Careful");
		button("Security").click();
		Locator current = field("Current password");
		Locator replacement = field("New password");
		current.fill("not-the-password");
		replacement.fill("a-brand-new-password");
		button("Change password").click();
		assertThat(current).hasAccessibleDescription("This is not your current password.");

		current.fill(WalletApi.PASSWORD);
		button("Change password").click();
		assertThat(this.page.getByText("Your password is changed")).isVisible();

		button("Back to wallet").click();
		button("Log out").click();
		logIn(this.wallet.mobileNumberOf("Careful"), "a-brand-new-password");
		assertThat(heading("Careful")).isVisible();
	}

	@Test
	void aPasswordChangeWithALostReplySaysThatItMayHaveWorked() {
		this.wallet.openAccount("Unsure");
		loseTheFirstReplyTo("**/api/me/password");
		logInAs("Unsure");
		button("Security").click();
		field("Current password").fill(WalletApi.PASSWORD);
		field("New password").fill("a-brand-new-password");
		button("Change password").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("The server did not answer, so your password may or may "
				+ "not have changed. Try again. If your current password is refused, the new one is already active.");
		button("Change password").click();

		assertThat(field("Current password")).hasAccessibleDescription(
				"This is not your current password. If the last try went through, the new one is already active.");
	}

	@Test
	void aCustomerLogsOutALostPhone() {
		this.wallet.openAccount("Lost Phone");
		String lostPhone = this.wallet.tokenOf("Lost Phone");
		logInAs("Lost Phone");
		button("Security").click();
		Locator devices = this.page.getByRole(AriaRole.LISTITEM);
		assertThat(devices).hasCount(2);
		assertThat(devices.first()).containsText(Pattern.compile("Chrome on .+ \\(this device\\)|Edge on .+ \\(this device\\)"));

		button("Log out Unknown device").click();

		assertThat(devices).hasCount(1);
		assertThat(this.wallet.getWithToken(lostPhone, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void saysWhenALostPhoneMayStillBeLoggedIn() {
		this.wallet.openAccount("Unlucky Phone");
		String lostPhone = this.wallet.tokenOf("Unlucky Phone");
		logInAs("Unlucky Phone");
		button("Security").click();
		this.page.route("**/api/sessions/*",
				(route) -> route.fulfill(new Route.FulfillOptions().setStatus(503).setBody("{}")));

		button("Log out Unknown device").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("That device is still logged in. Try again.");
		assertThat(this.wallet.getWithToken(lostPhone, "/api/me")).hasStatus(HttpStatus.OK);
	}

	@Test
	void aLostReplyDoesNotHideThatADeviceIsLoggedOut() {
		this.wallet.openAccount("Lucky Phone");
		String lostPhone = this.wallet.tokenOf("Lucky Phone");
		logInAs("Lucky Phone");
		button("Security").click();
		this.page.route("**/api/sessions/*", (route) -> {
			route.fetch();
			route.abort();
		});

		button("Log out Unknown device").click();

		assertThat(this.page.getByRole(AriaRole.LISTITEM)).hasCount(1);
		assertThat(this.page.getByRole(AriaRole.ALERT)).isHidden();
		assertThat(this.wallet.getWithToken(lostPhone, "/api/me")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void theKeyboardFocusStaysNearADeviceThatIsGone() {
		this.wallet.openAccount("Key Phone");
		this.wallet.tokenOf("Key Phone");
		logInAs("Key Phone");
		button("Security").click();

		button("Log out Unknown device").press("Enter");

		assertThat(this.page.getByRole(AriaRole.LISTITEM)).hasCount(1);
		assertThat(heading("Where you are logged in")).isFocused();
	}

	@Test
	void aCustomerSeesThatAStrangerTriedToGetIn() {
		this.wallet.openAccount("Watchful");
		String mobileNumber = this.wallet.mobileNumberOf("Watchful");
		this.wallet.loginWithBrowser("Your wallet is blocked. Call 0917 000 0000", mobileNumber, "not-the-password");
		this.wallet.loginWithBrowser("Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0",
				mobileNumber, "not-the-password");
		logInAs("Watchful");
		assertThat(heading("Watchful")).isVisible();
		button("Log out").click();
		logInAs("Watchful");

		button("Security").click();

		Locator logins = entries();
		assertThat(logins).hasCount(5);
		assertThat(logins.nth(0)).containsText(Pattern.compile("Logged in (Chrome|Edge) on "));
		assertThat(logins.nth(1)).containsText(Pattern.compile("Logged in on a new device (Chrome|Edge) on "));
		assertThat(logins.nth(2)).containsText("Wrong password on a new device Firefox on Linux");
		// Strangers choose this text, so the page does not repeat it.
		assertThat(logins.nth(3)).containsText("Wrong password on a new device Unknown device");
	}

	@Test
	void logsOutWhenNobodyUsesThePage() {
		this.wallet.openAccount("Forgot To Log Out");
		this.page.clock().install();
		this.page.reload();
		logInAs("Forgot To Log Out");
		assertThat(heading("Forgot To Log Out")).isVisible();

		this.page.clock().runFor(4 * 60_000);
		assertThat(heading("Forgot To Log Out")).isVisible();
		this.page.clock().runFor(2 * 60_000);

		assertThat(heading("Log in")).isVisible();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("nobody used the page for 5 minutes");
	}

	/** People can read a long list with only the wheel of the mouse. */
	@Test
	void scrollingKeepsThePageOpen() {
		this.wallet.openAccount("Wheel Reader");
		this.page.clock().install();
		this.page.reload();
		logInAs("Wheel Reader");
		assertThat(heading("Wheel Reader")).isVisible();

		this.page.clock().runFor(3 * 60_000);
		this.page.mouse().wheel(0, 100);
		this.page.waitForTimeout(200);
		this.page.clock().runFor(3 * 60_000);
		assertThat(heading("Wheel Reader")).isVisible();
		this.page.clock().runFor(130_000);

		assertThat(heading("Log in")).isVisible();
	}

	@Test
	void someoneWhoIsStillThereCanStayLoggedIn() {
		this.wallet.openAccountWith("Slow Typist", "100.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Slow Typist");
		button("Send money").click();
		field("Amount").fill("12");
		this.page.clock().runFor(3 * 60_000);
		assertThat(button("Stay logged in")).isHidden();

		this.page.clock().runFor(70_000);
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("You will be logged out in less than a minute");
		assertThat(field("Amount")).isFocused();
		button("Stay logged in").click();
		assertThat(button("Stay logged in")).isHidden();
		assertThat(field("Amount")).isFocused();

		this.page.clock().runFor(3 * 60_000);
		assertThat(field("Amount")).hasValue("12");
		this.page.clock().runFor(70_000);
		assertThat(button("Stay logged in")).isVisible();
		field("Amount").press("5");
		assertThat(button("Stay logged in")).isHidden();
		assertThat(field("Amount")).hasValue("125");
	}

	/** Otherwise the tap would go to the button behind the warning. */
	@Test
	void theIdleWarningStaysUnderAFinger() {
		this.wallet.openAccount("Slow Finger");
		this.page.clock().install();
		this.page.reload();
		logInAs("Slow Finger");
		assertThat(heading("Slow Finger")).isVisible();
		this.page.clock().runFor(250_000);
		button("Stay logged in").hover();

		this.page.mouse().down();
		this.page.clock().runFor(20_000);
		assertThat(button("Stay logged in")).isVisible();
		this.page.mouse().up();

		assertThat(button("Stay logged in")).isHidden();
		assertThat(heading("Slow Finger")).isVisible();
	}

	/** The keyboard of a phone covers the bottom of the page. */
	@Test
	void theIdleWarningIsAtTheTop() {
		this.wallet.openAccount("Phone Typist");
		this.page.clock().install();
		this.page.reload();
		logInAs("Phone Typist");
		assertThat(heading("Phone Typist")).isVisible();
		this.page.clock().runFor(250_000);

		assertThat(this.page.locator(".idle-warning")).isVisible();
		assertThat(this.page.locator(".idle-warning").boundingBox().y).isZero();
	}

	/** Browsers do not always say that the page is seen again, and the next check can be seconds away. */
	@Test
	void usingThePageTooLateDoesNotKeepTheLogin() {
		this.wallet.openAccountWith("Sleeping Laptop", "100.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Sleeping Laptop");
		assertThat(heading("Sleeping Laptop")).isVisible();
		long now = ((Number) this.page.evaluate("Date.now()")).longValue();
		this.page.clock().setSystemTime(now + 60 * 60_000);

		this.page.mouse().wheel(0, 100);

		assertThat(heading("Log in")).isVisible();
	}

	@Test
	void aCodeThatEndsEarlyLeavesTimeForTheIdleWarning() {
		UUID account = this.wallet.openAccountWith("Patient Queuer", "1000.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Patient Queuer");
		getCode();
		assertThat(this.page.locator(".cash-code")).isVisible();
		this.page.clock().runFor(6 * 60_000);
		assertThat(this.page.locator(".cash-code")).isVisible();

		// A new code, from another device, ends the first.
		this.wallet.cashOutCodeAs("Patient Queuer", account, "100.00");
		this.page.clock().runFor(4000);
		assertThat(this.page.getByText("no longer works")).isVisible();
		this.page.clock().runFor(20_000);

		assertThat(button("Stay logged in")).isVisible();
		this.page.clock().runFor(70_000);
		assertThat(heading("Log in")).isVisible();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Security", "Counter", "Can’t reach the server" })
	void everyScreenWarnsBeforeTheIdleLogout(String screen) {
		this.wallet.openAccount("Screen Visitor");
		this.page.clock().install();
		this.page.reload();
		this.page.clock().runFor(250_000);
		assertThat(button("Stay logged in")).isHidden();
		if (screen.equals("Counter")) {
			logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		}
		else {
			logInAs("Screen Visitor");
			assertThat(heading("Screen Visitor")).isVisible();
		}
		if (screen.equals("Security")) {
			button("Security").click();
		}
		else if (screen.startsWith("Can’t")) {
			this.page.route("**/api/me", Route::abort);
			this.page.reload();
		}
		assertThat(heading(screen)).isVisible();

		this.page.clock().runFor(250_000);
		assertThat(button("Stay logged in")).isVisible();
		// Screen readers click without a key or a pointer.
		button("Stay logged in").dispatchEvent("click");
		assertThat(button("Stay logged in")).isHidden();
		this.page.clock().runFor(2 * 60_000);
		assertThat(heading(screen)).isVisible();
		this.page.clock().runFor(190_000);

		assertThat(heading("Log in")).isVisible();
		assertThat(button("Stay logged in")).isHidden();
	}

	@Test
	void aSlowWalletDoesNotAppearAfterLoggingOut() {
		this.wallet.openAccountWith("Slow Loader", "123.00");
		logInAs("Slow Loader");
		assertThat(heading("Slow Loader")).isVisible();
		Runnable answer = tryAgainWithoutAnAnswerFrom("**/entries?*");

		button("Log out").click();
		answer.run();

		assertThat(heading("Log in")).isVisible();
		assertThat(balance()).hasCount(0);
	}

	@Test
	void aSlowCounterDoesNotReplaceTheWalletOfTheNextPerson() {
		this.wallet.openAccountWith("After Agent", "123.00");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(heading("Counter")).isVisible();
		Runnable answer = tryAgainWithoutAnAnswerFrom("**/api/me");

		button("Log out").click();
		logInAs("After Agent");
		assertThat(balance()).hasText("₱123.00");
		answer.run();

		assertThat(heading("Counter")).hasCount(0);
		assertThat(balance()).hasText("₱123.00");
	}

	@Test
	void aSlowWalletDoesNotAppearAfterTheIdleLogout() {
		this.wallet.openAccountWith("Slow And Idle", "123.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Slow And Idle");
		assertThat(heading("Slow And Idle")).isVisible();
		Runnable answer = tryAgainWithoutAnAnswerFrom("**/entries?*");

		// The computer slept: the time jumped, but the request did not time out yet.
		long now = ((Number) this.page.evaluate("Date.now()")).longValue();
		this.page.clock().setSystemTime(now + 6 * 60_000);
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		assertThat(heading("Log in")).isVisible();
		answer.run();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("nobody used the page for 5 minutes");
		assertThat(balance()).hasCount(0);
	}

	@Test
	void theWayBackToTheWalletIsBusyUntilTheWalletIsShown() {
		this.wallet.openAccountWith("Slow Return", "123.00");
		logInAs("Slow Return");
		button("Security").click();
		Runnable answer = holdTheAnswerFrom("**/entries?*", () -> button("Back to wallet").click());

		assertThat(button("Back to wallet")).hasAttribute("aria-disabled", "true");
		answer.run();

		assertThat(balance()).hasText("₱123.00");
	}

	@Test
	void tryingAgainIsBusyUntilTheWalletIsShown() {
		this.wallet.openAccountWith("Slow Retry", "123.00");
		logInAs("Slow Retry");
		assertThat(balance()).hasText("₱123.00");
		Runnable answer = tryAgainWithoutAnAnswerFrom("**/entries?*");

		assertThat(button("Try again")).hasAttribute("aria-disabled", "true");
		answer.run();

		assertThat(balance()).hasText("₱123.00");
	}

	@Test
	void theLoginButtonStaysBusyUntilTheWalletIsShown() {
		this.wallet.openAccountWith("Slow Start", "123.00");
		Runnable answer = holdTheAnswerFrom("**/entries?*", () -> logInAs("Slow Start"));

		assertThat(button("Log in")).hasAttribute("aria-disabled", "true");
		answer.run();

		assertThat(balance()).hasText("₱123.00");
	}

	@Test
	void theLoginButtonWorksAgainIfTheWalletCannotBeLoaded() {
		this.wallet.openAccountWith("Refused Start", "123.00");
		this.page.route("**/api/accounts", (route) -> route.fulfill(new Route.FulfillOptions().setStatus(403)
			.setContentType("application/json")
			.setBody("{\"detail\":\"Not now\"}")));
		logInAs("Refused Start");
		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("Not now");
		this.page.unroute("**/api/accounts");

		button("Log in").click();

		assertThat(balance()).hasText("₱123.00");
	}

	@Test
	void saysThatThePageIsLoadingAfterAReload() {
		this.wallet.openAccountWith("Slow Reload", "123.00");
		logInAs("Slow Reload");
		assertThat(balance()).hasText("₱123.00");
		Runnable answer = holdTheAnswerFrom("**/entries?*", this.page::reload);

		assertThat(this.page.getByRole(AriaRole.MAIN)).hasText("Loading…");
		answer.run();

		assertThat(balance()).hasText("₱123.00");
		assertThat(this.page.getByText("Loading…")).hasCount(0);
	}

	/** Otherwise the page would say that it is loading forever. */
	@Test
	void aReloadThatIsRefusedCanBeTriedAgain() {
		this.wallet.openAccountWith("Refused Reload", "123.00");
		logInAs("Refused Reload");
		assertThat(balance()).hasText("₱123.00");
		this.page.route("**/api/accounts", (route) -> route.fulfill(new Route.FulfillOptions().setStatus(429)
			.setContentType("application/json")
			.setBody("{}")));
		this.page.reload();
		assertThat(this.page.getByText("Loading…")).hasCount(0);
		this.page.unroute("**/api/accounts");

		button("Try again").click();

		assertThat(balance()).hasText("₱123.00");
	}

	@Test
	void aSlowWalletDoesNotAppearAfterAnIdleLogoutOnTheLoginPage() {
		this.wallet.openAccountWith("Idle Start", "123.00");
		this.page.clock().install();
		this.page.reload();
		Runnable answer = holdTheAnswerFrom("**/entries?*", () -> logInAs("Idle Start"));

		long now = ((Number) this.page.evaluate("Date.now()")).longValue();
		this.page.clock().setSystemTime(now + 6 * 60_000);
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("nobody used the page for 5 minutes");
		answer.run();

		assertThat(heading("Log in")).isVisible();
		assertThat(balance()).hasCount(0);
		assertThat(button("Log in")).isEnabled();
	}

	@Test
	void anExpiredLoginReturnsToTheLoginPage() {
		this.wallet.openAccountWith("Expired", "100.00");
		logInAs("Expired");
		button("Send money").click();
		this.page.route("**/api/**", (route) -> route.fulfill(new Route.FulfillOptions().setStatus(401)));

		enterPayment("Friend", "10");

		assertThat(heading("Log in")).isVisible();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Your login has expired");
	}

	@Test
	void theWalletRefreshesWhenSeenAgainEvenIfTheTabWasSwitchedDuringTheLoad() {
		UUID account = this.wallet.openAccountWith("Tab Switcher", "100.00");
		Runnable answer = holdTheAnswerFrom(REQUESTS, () -> logInAs("Tab Switcher"));
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		answer.run();
		assertThat(balance()).hasText("₱100.00");
		this.wallet.cashIn(WalletApi.newKey(), account, "50.00");

		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");

		assertThat(balance()).hasText("₱150.00");
	}

	@Test
	void showsOnlyMoneyInOrOnlyMoneyOut() {
		UUID account = this.wallet.openAccountWith("Entry Filter", "100.00");
		UUID friend = this.wallet.openAccount("Friend");
		logInAs("Entry Filter");
		assertThat(entries()).hasCount(1);

		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(this.page.locator(".empty").getByText("No entries of this kind")).isVisible();
		assertThat(entries()).hasCount(0);

		this.wallet.transfer(WalletApi.newKey(), account, friend, "30.00");
		button("Refresh").click();
		assertThat(entries()).hasCount(1);
		assertThat(entries().first()).containsText("−30.00");

		this.page.getByLabel("Show").selectOption("All entries");
		assertThat(entries()).hasCount(2);
	}

	@Test
	void screenReadersHearThatTheWalletIsRefreshed() {
		UUID account = this.wallet.openAccountWith("Refresh Listener", "1000.00");
		logInAs("Refresh Listener");
		assertThat(balance()).hasText("₱1,000.00");
		this.wallet.cashIn(WalletApi.newKey(), account, "5.00");

		// Nobody asked for this refresh, so it must not interrupt.
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		assertThat(balance()).hasText("₱1,005.00");
		assertThat(status("Up to date")).hasCount(0);

		button("Refresh").click();
		assertThat(status("Up to date. Balance ₱1,005.00.")).hasCount(1);
		assertThat(button("Refresh")).isFocused();

		this.page.route("**/entries?*", Route::abort);
		button("Refresh").click();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Can’t reach the server");
		assertThat(status("Up to date")).hasCount(0);
	}

	@Test
	void screenReadersHearHowManyEntriesTheFilterShows() {
		UUID account = this.wallet.openAccount("Filter Listener");
		for (int i = 0; i < 21; i++) {
			this.wallet.cashIn(WalletApi.newKey(), account, "1.00");
		}
		logInAs("Filter Listener");
		assertThat(entries()).hasCount(20);

		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(status("No entries of this kind.")).hasCount(1);
		this.page.getByLabel("Show").selectOption("Money in");
		assertThat(status("The latest 20 entries")).hasCount(1);

		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Friend"), "3.00");
		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(status("1 entry")).hasCount(1);
	}

	@Test
	void aSlowRefreshDoesNotTalkOverTheFilter() {
		this.wallet.openAccountWith("Fast Listener", "100.00");
		logInAs("Fast Listener");
		assertThat(balance()).hasText("₱100.00");
		this.page.getByLabel("Show").selectOption("Money in");
		assertThat(status("1 entry")).hasCount(1);
		Runnable answer = holdTheAnswerFrom("**/entries?direction=IN", () -> button("Refresh").click());
		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(status("No entries of this kind.")).hasCount(1);

		answer.run();

		assertThat(status("Up to date")).hasCount(0);
		assertThat(status("No entries of this kind.")).hasCount(1);
	}

	@Test
	void aSlowAnswerForTheOldFilterIsIgnored() {
		this.wallet.openAccountWith("Fast Clicker", "100.00");
		logInAs("Fast Clicker");
		assertThat(entries()).hasCount(1);
		List<Route> held = new ArrayList<>();
		this.page.route("**/entries?direction=IN", held::add);

		this.page.getByLabel("Show").selectOption("Money in");
		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(this.page.locator(".empty").getByText("No entries of this kind")).isVisible();
		this.page.waitForResponse("**/entries?direction=IN", () -> held.forEach(Route::resume));
		this.page.waitForTimeout(200);

		assertThat(entries()).hasCount(0);
	}

	@Test
	void olderEntriesCannotBeAddedWhileTheFilterChanges() {
		UUID account = this.wallet.openAccount("Filter Hurry");
		for (int i = 0; i < 23; i++) {
			this.wallet.cashIn(WalletApi.newKey(), account, "1.00");
		}
		logInAs("Filter Hurry");
		assertThat(entries()).hasCount(20);
		assertThat(button("Show older entries")).isVisible();
		Runnable answer = holdTheAnswerFrom("**/entries?direction=IN",
				() -> this.page.getByLabel("Show").selectOption("Money in"));

		assertThat(button("Show older entries")).isHidden();
		answer.run();

		assertThat(entries()).hasCount(20);
		button("Show older entries").click();
		assertThat(entries()).hasCount(23);
	}

	@Test
	void olderEntriesThatArriveAfterTheListStartedAgainAreIgnored() {
		UUID account = this.wallet.openAccount("Filter Undo");
		for (int i = 0; i < 43; i++) {
			this.wallet.cashIn(WalletApi.newKey(), account, "1.00");
		}
		logInAs("Filter Undo");
		button("Show older entries").click();
		assertThat(entries()).hasCount(40);
		Runnable answer = holdTheAnswerFrom("**/entries?direction=BOTH&before=*",
				() -> button("Show older entries").click());

		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(entries()).hasCount(0);
		this.page.getByLabel("Show").selectOption("All entries");
		assertThat(entries()).hasCount(20);
		answer.run();

		assertThat(entries()).hasCount(20);
		assertThat(button("Show older entries")).isVisible();
	}

	@Test
	void loadsOlderEntriesOnRequest() {
		UUID account = this.wallet.openAccount("Regular");
		for (int i = 0; i < 23; i++) {
			this.wallet.cashIn(WalletApi.newKey(), account, "1.00");
		}
		logInAs("Regular");
		assertThat(entries()).hasCount(20);

		button("Show older entries").click();

		assertThat(entries()).hasCount(23);
		assertThat(button("Show older entries")).isHidden();
	}

	@Test
	void theKeyboardFocusMovesToTheOlderEntries() {
		UUID account = this.wallet.openAccount("Key Regular");
		for (int peso = 1; peso <= 23; peso++) {
			this.wallet.cashIn(WalletApi.newKey(), account, peso + ".00");
		}
		logInAs("Key Regular");

		button("Show older entries").press("Enter");

		assertThat(entries()).hasCount(23);
		assertThat(entries().nth(20).getByRole(AriaRole.BUTTON)).isFocused();
	}

	@Test
	void theKeyboardFocusReturnsToTheEntryThatWasOpened() {
		UUID account = this.wallet.openAccountWith("Key Opener", "100.00");
		this.wallet.transfer(WalletApi.newKey(), account, this.wallet.openAccount("Friend"), "30.00");
		logInAs("Key Opener");

		button("Cash in").press("Enter");
		button("Close").press("Enter");
		assertThat(button("Cash in")).isFocused();

		// The filter shows the same entry in a new row.
		button("Cash in").press("Enter");
		this.page.getByLabel("Show").selectOption("Money in");
		assertThat(entries()).hasCount(1);
		button("Close").press("Enter");
		assertThat(button("Cash in")).isFocused();

		button("Cash in").press("Enter");
		this.page.getByLabel("Show").selectOption("Money out");
		assertThat(button("Cash in")).hasCount(0);
		button("Close").press("Enter");
		assertThat(button("Send money")).isFocused();
	}

	@ParameterizedTest
	@CsvSource({ "Cash in, Cash in", "Statement, Download a statement", "Send money, Send money",
			"Ask for money, Ask for money", "Cash out, Cash out", "Security, Security" })
	void theBackButtonReturnsToTheWalletBeforeItLeaves(String elsewhere, String title) {
		String person = "Back " + elsewhere;
		this.wallet.openAccountWith(person, "100.00");
		logInAs(person);
		assertThat(balance()).isVisible();
		String address = this.page.url();
		button(elsewhere).click();
		assertThat(heading(title)).isVisible();
		assertThat(this.page.url()).isEqualTo(address);
		assertThat(this.page.evaluate("JSON.stringify(history.state)")).isEqualTo("{\"depth\":1}");

		this.page.goBack();

		assertThat(button("Send money")).isVisible();
		assertThat(balance()).hasText("₱100.00");
		assertTheBackButtonLeaves();
	}

	@ParameterizedTest
	@CsvSource({ "Statement, Close", "Security, Back to wallet" })
	void theBackButtonLeavesAtOnceAfterSomethingWasClosed(String elsewhere, String close) {
		String person = "Closed " + elsewhere;
		this.wallet.openAccountWith(person, "100.00");
		logInAs(person);
		for (int i = 0; i < 2; i++) {
			button(elsewhere).click();
			button(close).click();
			assertThat(button("Send money")).isVisible();
		}

		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonReturnsToTheFormUnderAnEntry() {
		this.wallet.openAccountWith("Back Form", "100.00");
		logInAs("Back Form");
		button("Send money").click();
		field("Amount").fill("12.");
		button("Cash in").click();
		assertThat(heading("Cash in")).isVisible();

		this.page.goBack();
		assertThat(field("Amount")).hasValue("12.");
		assertThat(button("Cash in")).isFocused();
		this.page.goBack();

		assertThat(button("Send money")).isFocused();
		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonReturnsFromTheReviewToTheFilledForm() {
		this.wallet.openAccountWith("Back Review", "100.00");
		this.wallet.openAccount("Friend");
		logInAs("Back Review");
		button("Send money").click();
		field("Note (optional)").fill("Merienda");
		enterPayment("Friend", "12");
		assertThat(heading("Check the details")).isFocused();

		this.page.goBack();
		assertThat(field("Amount")).hasValue("12");
		assertThat(field("Note (optional)")).hasValue("Merienda");
		this.page.goBack();

		assertThat(button("Send money")).isFocused();
		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonReturnsFromTheReviewToTheFormOfTheAgent() {
		this.wallet.openAccount("Back Customer");
		cashInAsNewAgent("Back Reviewer", 0);
		assertThat(heading("Counter")).isVisible();
		enterPayment("Back Customer", "300");
		assertThat(heading("Check the details")).isFocused();

		this.page.goBack();

		assertThat(field("Amount")).hasValue("300");
		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonDoesNotBringBackAPaymentThatWasMade() {
		UUID account = this.wallet.openAccountWith("Back Payer", "100.00");
		this.wallet.openAccount("Friend");
		logInAs("Back Payer");
		button("Send money").click();
		enterPayment("Friend", "20");
		button("Send ₱20.00").click();
		assertThat(this.page.getByText("Posted", exact())).isVisible();

		this.page.goBack();
		assertThat(button("Send money")).isVisible();
		this.page.goForward();
		this.page.waitForTimeout(200);

		assertThat(button("Send money")).isVisible();
		assertThat(this.page.getByText("Posted", exact())).hasCount(0);
		assertThat(this.wallet.balanceOf(account)).isEqualTo("80.00");
		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonDoesNotDropAPaymentWithAnUnknownResult() {
		UUID account = this.wallet.openAccountWith("Back Unsure", "500.00");
		this.wallet.openAccount("Friend");
		List<String> keys = new ArrayList<>();
		List<Route> held = holdTheFirstReplyTo(PAYMENTS, keys);
		logInAs("Back Unsure");
		button("Send money").click();
		enterPayment("Friend", "200");
		button("Send ₱200.00").click();
		this.page.waitForCondition(() -> !held.isEmpty());

		this.page.goBack();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Wait for the answer");
		held.getFirst().abort();
		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("It will only go through once");
		for (int i = 0; i < 2; i++) {
			this.page.goBack();
			assertThat(heading("Check the details")).isFocused();
		}
		button("Try again").click();

		assertThat(this.page.getByText("Posted", exact())).isVisible();
		assertThat(keys).hasSize(2);
		assertThat(keys.getFirst()).isEqualTo(keys.getLast());
		assertThat(this.wallet.balanceOf(account)).isEqualTo("300.00");
		this.page.goBack();
		assertThat(button("Send money")).isVisible();
		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonReturnsToTheCounterBeforeItLeaves() {
		cashInAsNewAgent("Back Agent", 1);
		assertThat(heading("Counter")).isVisible();
		button("Cash out").click();
		field("Code").fill("123");
		button("Take back ₱1.00 from Ba••• C.").click();
		assertThat(heading("Take back this cash-in?")).isVisible();
		this.page.goBack();
		assertThat(field("Code")).hasValue("123");

		button("Cash in").click();
		enterPayment("Back Agent's Customer", "300");
		assertThat(heading("Check the details")).isVisible();
		this.page.goBack();
		assertThat(heading("Cash in for a customer")).isFocused();

		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonDoesNotDropACashOutWithAnUnknownResult() {
		UUID account = this.wallet.openAccountWith("Back Taker", "1000.00");
		String code = WalletApi.read(this.wallet.cashOutCodeAs("Back Taker", account, "400.00"), "$.code");
		loseTheFirstReplyTo("**/api/cash-outs");
		cashInAsNewAgent("Back Cashier", 0);
		assertThat(heading("Counter")).isVisible();
		enterCode("Back Taker", code);
		assertThat(button("Try again")).isVisible();

		this.page.goBack();
		assertThat(heading("Cash out for a customer")).isFocused();
		button("Try again").click();

		assertThat(this.page.getByText("Give ₱400.00 to Ba••• T.")).isVisible();
	}

	@Test
	void theBackAndForwardButtonsShowNothingAfterALogout() {
		this.wallet.openAccountWith("Back Leaver", "123.00");
		this.wallet.openAccountWith("Back Next", "45.00");
		this.page.clock().install();
		this.page.reload();
		logInAs("Back Leaver");
		button("Cash in").click();
		button("Log out").click();
		assertThat(heading("Log in")).isVisible();
		this.page.waitForFunction("!history.state?.depth");
		this.page.goForward();
		assertThat(heading("Log in")).isVisible();

		logInAs("Back Leaver");
		button("Security").click();
		assertThat(heading("Security")).isVisible();
		letTheLoginGoIdle();
		logInAs("Back Next");
		assertThat(balance()).hasText("₱45.00");
		this.page.waitForFunction("!history.state?.depth");
		this.page.goForward();
		this.page.waitForTimeout(200);

		assertThat(balance()).hasText("₱45.00");
		assertThat(button("Send money")).isVisible();
		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonLeavesAtOnceAfterAReloadOfTheSecurityPage() {
		this.wallet.openAccountWith("Back Reloader", "100.00");
		logInAs("Back Reloader");
		button("Security").click();
		assertThat(heading("Security")).isVisible();
		this.page.reload();
		assertThat(button("Send money")).isVisible();

		assertTheBackButtonLeaves();
	}

	@Test
	void theBackButtonOnSecurityWorksAgainAfterALostConnection() {
		this.wallet.openAccountWith("Back Refused", "100.00");
		logInAs("Back Refused");
		button("Security").click();
		assertThat(heading("Security")).isVisible();
		this.page.route("**/api/me", Route::abort);
		this.page.goBack();
		assertThat(heading("Can’t reach the server")).isVisible();
		this.page.unroute("**/api/me");

		button("Try again").click();

		assertThat(balance()).hasText("₱100.00");
		assertTheBackButtonLeaves();
	}

	@Test
	void theListStaysCompleteWhenMoneyArrivesWhileReadingOlderEntries() {
		UUID account = this.wallet.openAccount("Busy");
		for (int peso = 1; peso <= 23; peso++) {
			this.wallet.cashIn(WalletApi.newKey(), account, peso + ".00");
		}
		logInAs("Busy");
		assertThat(entries()).hasCount(20);
		this.wallet.cashIn(WalletApi.newKey(), account, "24.00");

		button("Show older entries").click();
		assertThat(button("Show older entries")).isHidden();
		button("Refresh").click();

		String[] newestFirst = IntStream.iterate(24, (peso) -> peso >= 1, (peso) -> peso - 1)
			.mapToObj((peso) -> "+" + peso + ".00")
			.toArray(String[]::new);
		assertThat(this.page.locator(".entry-amount")).hasText(newestFirst);
	}

	@Test
	void downloadsTheStatementOfAMonth() throws IOException {
		this.wallet.openAccountWith("Bookkeeper", "100.00");
		String thisMonth = YearMonth.now(ZoneId.of("Asia/Manila")).toString();
		logInAs("Bookkeeper");
		button("Statement").click();
		assertThat(this.page.getByLabel("Month")).hasValue(thisMonth);

		Download download = this.page.waitForDownload(() -> button("Download").click());

		assertThat(download.suggestedFilename()).isEqualTo("wallet-statement-" + thisMonth + ".csv");
		assertThat(Files.readString(download.path())).startsWith("\uFEFFDate,").contains(",Cash in,,100.00,100.00,");
	}

	/** For example the login page of a hotel network. */
	@Test
	void doesNotSaveSomethingElseAsAStatement() {
		this.wallet.openAccountWith("Hotel Bookkeeper", "100.00");
		List<Download> downloads = new ArrayList<>();
		this.page.onDownload(downloads::add);
		this.page.route("**/statement?month=*", (route) -> route
			.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<h1>Welcome</h1>")));
		logInAs("Hotel Bookkeeper");
		button("Statement").click();
		button("Download").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Can’t reach the server");
		assertThat(downloads).isEmpty();
	}

	/** The server closes the connection if it can't read the rest. The last chunk, which marks the end, is missing. */
	@Test
	void doesNotSaveHalfAStatement() throws IOException {
		this.wallet.openAccountWith("Half Bookkeeper", "100.00");
		List<Download> downloads = new ArrayList<>();
		this.page.onDownload(downloads::add);
		logInAs("Half Bookkeeper");
		button("Statement").click();

		try (ServerSocket server = new ServerSocket(0)) {
			CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> sendHalfAStatement(server));
			this.page.route("**/statement?month=*", (route) -> route
				.resume(new Route.ResumeOptions().setUrl("http://localhost:" + server.getLocalPort() + "/")));
			button("Download").click();

			assertThat(this.page.getByRole(AriaRole.ALERT)).containsText("Can’t reach the server");
			assertThat(answer).succeedsWithin(Duration.ofSeconds(5));
		}
		assertThat(downloads).isEmpty();
	}

	private static void sendHalfAStatement(ServerSocket server) {
		try (Socket socket = server.accept()) {
			BufferedReader request = new BufferedReader(new InputStreamReader(socket.getInputStream()));
			while (!request.readLine().isEmpty()) {
				// Only the end of the headers matters.
			}
			socket.getOutputStream()
				.write("HTTP/1.1 200 OK\r\nContent-Type: text/csv\r\nTransfer-Encoding: chunked\r\n\r\n10\r\nDate,Time,Detail\r\n"
					.getBytes(StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Test
	void showsANameAsTextEvenIfItLooksLikeHtml() {
		this.wallet.openAccount("<img src=x>");
		logInAs("<img src=x>");

		assertThat(heading("<img src=x>")).isVisible();
	}

	@Test
	void fitsASmallPhone() {
		this.wallet.openAccountWith("Small Phone", "9999999999.99");
		this.page.setViewportSize(320, 640);
		logInAs("Small Phone");
		assertThat(balance()).hasText("₱9,999,999,999.99");
		assertThat(entries()).hasCount(1);

		assertThat(this.page.evaluate("document.documentElement.scrollWidth")).isEqualTo(320);
	}

	/** A phone at 200% zoom has half the width, and a phone with large text has twice the font size. */
	@ParameterizedTest
	@CsvSource({ "195, 400, 16", "390, 800, 32", "320, 640, 32" })
	void everythingCanBeReadWithLargeText(int width, int height, int fontSize) {
		String person = "Maximiliana Zoom" + width;
		String friend = "Bartholomew Zoom" + width;
		UUID account = this.wallet.openAccountWith(person, "1234567.89");
		UUID friendsAccount = this.wallet.openAccount(friend);
		this.wallet.transferWithNote(WalletApi.newKey(), account, friendsAccount, "1234.50", "x".repeat(100));
		this.wallet.askForMoney(WalletApi.newKey(), account, friend, "1234567.89", "Merienda");
		block(person, "Cristeta Zoom" + width);
		this.wallet.askForMoney(WalletApi.newKey(), friendsAccount, person, "1234567.89", "Merienda");
		this.page.setViewportSize(width, height);
		this.page.evaluate("(size) => { document.documentElement.style.fontSize = `${size}px`; }", fontSize);
		assertFitsTheWidth(width);
		logInAs(person);

		assertThat(requests()).hasCount(2);
		assertThat(entries()).hasCount(2);
		assertIsReadable(heading(person), fontSize);
		assertIsReadable(requests().first().locator("div").first(), fontSize);
		assertIsReadable(entries().first().locator(".entry-details"), fontSize);
		assertFitsTheWidth(width);

		entries().first().getByRole(AriaRole.BUTTON).click();
		assertIsReadable(this.page.locator(".slip-amount"), fontSize);
		assertFitsTheWidth(width);

		button("Security").click();
		assertThat(this.page.locator(".devices li").first()).isVisible();
		assertIsReadable(heading("Security"), fontSize);
		assertIsReadable(this.page.locator(".devices li div").first(), fontSize);
		assertIsReadable(blockedPeople().first().locator("div"), fontSize);
		assertFitsTheWidth(width);
		button("Back to wallet").click();
		button("Log out").click();

		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(entries().first()).isVisible();
		assertIsReadable(heading("Counter"), fontSize);
		assertFitsTheWidth(width);
	}

	@Test
	void theCashDrawerFitsASmallPhone() {
		this.page.route("**/api/counter/{today,days/*}", (route) -> route.fulfill(new Route.FulfillOptions()
			.setContentType("application/json")
			.setBody("{\"received\":\"1234567.89\",\"paidOut\":\"1000000.00\",\"change\":\"234567.89\"}")));
		this.page.setViewportSize(320, 640);
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		assertThat(drawer().first()).hasText("1,234,567.89");
		assertThat(this.page.evaluate("document.documentElement.scrollWidth")).isEqualTo(320);

		this.page.getByLabel("Day").selectOption("6 days ago");
		assertThat(this.page.getByText(TAKEN_BACK_LATER)).isVisible();
		assertThat(drawer().first()).hasText("1,234,567.89");
		assertThat(this.page.evaluate("document.documentElement.scrollWidth")).isEqualTo(320);
	}

	/** Windows can replace all colors for people with weak eyesight, and then shadows are not drawn. */
	@Test
	void buttonsHaveAnEdgeWithoutTheColorsOfThePage() {
		this.page.emulateMedia(new Page.EmulateMediaOptions().setForcedColors(ForcedColors.ACTIVE));
		assertThat(button("Log in")).hasCSS("border-top-style", "solid");
		logIn(WalletApi.AGENT_MOBILE_NUMBER, WalletApi.AGENT_PASSWORD);
		Locator chosen = this.page.locator(".modes [aria-pressed=true]");
		Locator other = this.page.locator(".modes [aria-pressed=false]");
		assertThat(chosen).hasText("Cash in");
		assertThat(other).hasCSS("border-top-style", "solid");

		String background = "(button) => getComputedStyle(button).backgroundColor";
		assertThat(chosen.evaluate(background)).isNotEqualTo(other.evaluate(background));
	}

	@Test
	void aFailureFurtherDownThePageIsShown() {
		UUID account = this.wallet.openAccount("Far Down");
		for (int i = 0; i < 23; i++) {
			this.wallet.cashIn(WalletApi.newKey(), account, "1.00");
		}
		this.page.setViewportSize(390, 640);
		logInAs("Far Down");
		assertThat(entries()).hasCount(20);
		this.page.route("**/entries?*", Route::abort);
		Locator notice = this.page.getByRole(AriaRole.ALERT);
		button("Show older entries").scrollIntoViewIfNeeded();

		// Nobody asked for this refresh, so it must not move the page under the finger of the person.
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		assertThat(notice).containsText("Can’t reach the server");
		assertThat(notice).not().isInViewport();

		button("Show older entries").click();
		assertThat(notice).isInViewport();
	}

	@Test
	void aDeviceThatCouldNotBeLoggedOutIsMentionedInView() {
		this.wallet.openAccount("Far Phone");
		this.wallet.tokenOf("Far Phone");
		this.page.setViewportSize(390, 640);
		logInAs("Far Phone");
		button("Security").click();
		this.page.route("**/api/sessions/*", (route) -> route.fulfill(new Route.FulfillOptions().setStatus(404)
			.setContentType("application/json")
			.setBody("{\"detail\":\"This device is already logged out\"}")));

		button("Log out Unknown device").click();

		assertThat(this.page.getByRole(AriaRole.ALERT)).hasText("This device is already logged out");
		assertThat(this.page.getByRole(AriaRole.ALERT)).isInViewport();
	}

	private void logInAs(String person) {
		logIn(this.wallet.mobileNumberOf(person), WalletApi.PASSWORD);
	}

	private void logIn(String mobileNumber, String password) {
		field("Mobile number").fill(local(mobileNumber));
		password().fill(password);
		button("Log in").click();
	}

	/** Logs in as an agent of their own, whose list has only these cash-ins: 1 peso, then 2 pesos, and so on. */
	private void cashInAsNewAgent(String agent, int count) {
		UUID account = this.wallet.openAccount(agent + "'s Customer");
		this.jdbc.sql("UPDATE users SET role = 'AGENT' WHERE id = ?").param(this.wallet.userId(agent)).update();
		String token = WalletApi.read(this.wallet.login(this.wallet.mobileNumberOf(agent), WalletApi.PASSWORD),
				"$.accessToken");
		for (int peso = 1; peso <= count; peso++) {
			this.wallet.cashInWithToken(token, WalletApi.newKey(), account, peso + ".00");
		}
		logInAs(agent);
	}

	private void useUpTheAttemptsOfStrangers(String person) {
		for (int i = 0; i < 5; i++) {
			this.wallet.login(this.wallet.mobileNumberOf(person), "not-the-password");
		}
	}

	private void enterPayment(String recipient, String amount) {
		field("Mobile number").fill(local(this.wallet.mobileNumberOf(recipient)));
		this.page.getByLabel("Amount").fill(amount);
		button("Continue").click();
	}

	private void enterCode(String customer, String code) {
		button("Cash out").click();
		field("Mobile number").fill(local(this.wallet.mobileNumberOf(customer)));
		field("Code").fill(code);
		button("Pay out").click();
	}

	/** Gets a code for 400 pesos, and returns it the way the agent sends it. */
	private String getCode() {
		button("Cash out").click();
		field("Amount").fill("400");
		button("Get a code").click();
		return this.page.locator(".cash-code").innerText().replace(" ", "");
	}

	/** The way the customer sees it: 123456 becomes 123 456. */
	private static String shown(String code) {
		return code.substring(0, 3) + " " + code.substring(3);
	}

	private void askForMoney(String payer, String amount, String note) {
		field("Mobile number").fill(local(this.wallet.mobileNumberOf(payer)));
		field("Amount").fill(amount);
		field("Note (optional)").fill(note);
		sendRequest().click();
	}

	private Locator sendRequest() {
		return button("Send request");
	}

	/** The server does what it was asked, but the browser never hears about it. */
	private void loseTheFirstReplyTo(String url) {
		AtomicInteger posts = new AtomicInteger();
		this.page.route(url, (route) -> {
			if (route.request().method().equals("POST") && posts.incrementAndGet() == 1) {
				route.fetch();
				route.abort();
			}
			else {
				route.resume();
			}
		});
	}

	/** @param sent gets the idempotency key and the body of every request that has a key */
	private void loseTheFirstReplyTo(String url, List<String> sent) {
		loseTheFirstReplyTo(url);
		this.page.onRequest((request) -> {
			String key = request.headers().get("idempotency-key");
			if (key != null) {
				sent.add(key + " " + request.postData());
			}
		});
	}

	/** Answers the question of the browser with yes. */
	private void reloadAnyway() {
		this.page.onceDialog(Dialog::accept);
		this.page.reload();
	}

	/** The page before the wallet was an empty one. */
	private void assertTheBackButtonLeaves() {
		// The page goes back by itself when something is closed, which takes a moment.
		this.page.waitForFunction("!history.state?.depth");
		this.page.goBack();
		assertThat(this.page.url()).isEqualTo("about:blank");
	}

	/** Reloads the page in any case. */
	private boolean asksBeforeAReload() {
		List<String> questions = new ArrayList<>();
		Consumer<Dialog> answer = (dialog) -> {
			questions.add(dialog.type());
			dialog.accept();
		};
		this.page.onDialog(answer);
		this.page.reload();
		this.page.offDialog(answer);
		return questions.contains("beforeunload");
	}

	/** The computer slept, so nobody used the page for a while. Needs the clock of the test. */
	private void letTheLoginGoIdle() {
		letTheLoginGoIdle(6);
	}

	private void letTheLoginGoIdle(int minutes) {
		long now = ((Number) this.page.evaluate("Date.now()")).longValue();
		this.page.clock().setSystemTime(now + minutes * 60_000);
		this.page.evaluate("document.dispatchEvent(new Event('visibilitychange'))");
		assertThat(heading("Log in")).isVisible();
	}

	private void assertNothingIsUnfinishedAfterAReload(String person) {
		this.page.reload();
		assertThat(heading(person)).isFocused();
		assertThat(button("Try again")).hasCount(0);
	}

	/**
	 * The server does what it was asked, but the browser waits for the first reply.
	 *
	 * @param keys gets the idempotency key of every request
	 * @return the first request, once it was made
	 */
	private List<Route> holdTheFirstReplyTo(String url, List<String> keys) {
		List<Route> held = new ArrayList<>();
		this.page.route(url, (route) -> {
			keys.add(route.request().headers().get("idempotency-key"));
			if (held.isEmpty()) {
				route.fetch();
				held.add(route);
			}
			else {
				route.resume();
			}
		});
		return held;
	}

	/**
	 * Opens the page without a connection, then tries again when there is one.
	 *
	 * @return lets the browser have that answer
	 */
	private Runnable tryAgainWithoutAnAnswerFrom(String url) {
		this.page.route("**/api/me", Route::abort);
		this.page.reload();
		assertThat(heading("Can’t reach the server")).isVisible();
		this.page.unroute("**/api/me");
		return holdTheAnswerFrom(url, () -> button("Try again").click());
	}

	/**
	 * The server answers, but the first answer from this URL is held back.
	 *
	 * @param action makes the browser ask
	 * @return lets the browser have that answer
	 */
	private Runnable holdTheAnswerFrom(String url, Runnable action) {
		List<Runnable> answers = new ArrayList<>();
		this.page.route(url, (route) -> {
			if (answers.isEmpty()) {
				APIResponse response = route.fetch();
				answers.add(() -> route.fulfill(new Route.FulfillOptions().setResponse(response)));
			}
			else {
				route.resume();
			}
		});
		action.run();
		this.page.waitForCondition(() -> !answers.isEmpty());
		return () -> {
			this.page.waitForResponse(url, answers.getFirst()::run);
			this.page.waitForTimeout(200);
		};
	}

	private Locator recentRecipient(String maskedName, String person) {
		return button(maskedName + " " + local(this.wallet.mobileNumberOf(person)));
	}

	/** The line in the wallet about a code that still works. */
	private Locator openCode() {
		return this.page.locator(".open-code");
	}

	private Locator viewCode() {
		return button("View your cash-out code");
	}

	private Locator requests() {
		return this.page.locator(".requests").getByRole(AriaRole.LISTITEM);
	}

	/** After a request for money from that person. */
	private void block(String blocker, String asker) {
		String request = WalletApi.read(this.wallet.askForMoney(WalletApi.newKey(), this.wallet.openAccount(asker),
				blocker, "75.00", ""), "$.id");
		this.wallet.postWithToken(this.wallet.tokenOf(blocker), "/api/money-requests/" + request + "/block", "{}");
	}

	private Locator blockedPeople() {
		return this.page.locator(".blocked").getByRole(AriaRole.LISTITEM);
	}

	/** What screen readers say without moving the focus. */
	private Locator status(String message) {
		return this.page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText(message));
	}

	private Locator password() {
		return field("Password");
	}

	private Locator field(String label) {
		return this.page.getByLabel(label, new Page.GetByLabelOptions().setExact(true));
	}

	private Locator button(String name) {
		return this.page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private Locator heading(String name) {
		return this.page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private void assertFitsTheWidth(int width) {
		assertThat(this.page.evaluate("document.documentElement.scrollWidth")).isEqualTo(width);
	}

	/** At least a few letters fit on a line. */
	private static void assertIsReadable(Locator text, int fontSize) {
		assertThat(text.boundingBox().width).isGreaterThan(6 * fontSize);
	}

	private Locator balance() {
		return this.page.locator(".balance-amount");
	}

	/** Received, paid out and change. */
	private Locator drawer() {
		return this.page.locator(".drawer dd");
	}

	private Locator entries() {
		return this.page.locator("tbody").getByRole(AriaRole.ROW);
	}

	private static Page.GetByTextOptions exact() {
		return new Page.GetByTextOptions().setExact(true);
	}

	/** The way people write it: +639171234567 becomes 0917 123 4567. */
	private static String local(String mobileNumber) {
		return "0" + mobileNumber.substring(3, 6) + " " + mobileNumber.substring(6, 9) + " "
				+ mobileNumber.substring(9);
	}

}
