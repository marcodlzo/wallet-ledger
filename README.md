# Wallet Ledger

[![CI](https://github.com/marcodlzo/wallet-ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/marcodlzo/wallet-ledger/actions/workflows/ci.yml)

An e-wallet: register, cash in, send pesos to a mobile number, ask someone for money, and cash out. The interesting part is what happens when things go wrong. Two transfers race for the same balance, a phone loses signal and retries, or someone tries to spend another user's money.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/wallet-dark.png">
  <img src="docs/wallet.png" alt="The wallet as an open passbook: the balance on the left page, the ledger entries on the right page">
</picture>

Built with Java 21, Spring Boot 4, Spring Security, Spring Data JPA, PostgreSQL 18, Flyway, Testcontainers and Playwright. The web page is plain HTML, CSS and JavaScript, so there is no front-end build.

## How it protects money

| Risk | Protection | Proven by |
| --- | --- | --- |
| Rounding errors | Amounts are whole centavos in a `long`. JSON amounts are strings. | `MoneyTest` |
| Spending the same balance twice | Both account rows are locked before the balance is checked. | `ConcurrentTransferTest` |
| Deadlock when A pays B while B pays A | Rows are always locked in the same order. | `ConcurrentTransferTest` |
| A retry that pays twice | The `Idempotency-Key` header is claimed in the same database transaction as the transfer. | `ConcurrentTransferTest`, `LedgerApiTest` |
| A lost reply | The web page says that the result is unknown, and retries with the same key. | `WebAppTest` |
| Paying again after a lost reply and a logout or reload | The page remembers the payment and its key in this tab, and shows it again to the same person only. | `WebAppTest` |
| Paying the wrong person | The payer sees a masked name, such as "Be••• S.", before confirming. | `RecipientApiTest`, `WebAppTest` |
| Spending or viewing another user's money | Every request is checked against the owner of the account. | `LedgerApiTest`, `AccountApiTest` |
| Users creating money for themselves | Only an agent can cash in, and nobody can become an agent through the API. | `LedgerApiTest` |
| Guessed passwords | A mobile number has 5 attempts in 15 minutes, counted from the first one. All devices that never logged in to it share them. A device that did has 5 attempts of its own. | `UserApiTest`, `KnownDeviceApiTest` |
| A password that is easy to guess | A new password must not be a very common one or contain the user's own mobile number. This also counts for the agent. | `UserApiTest`, `SessionApiTest`, `AgentSetupTest` |
| A stranger who enters wrong passwords to lock the owner out | The stranger can't use up the attempts of the owner's own devices. | `KnownDeviceApiTest`, `WebAppTest` |
| Someone who tries to get in unnoticed | The Security page lists the last logins and wrong passwords, with the kind of device and whether it is new. | `LoginActivityApiTest`, `WebAppTest` |
| Cash collected with a code from a stolen login | Changing the password or logging out a device also ends the open cash-out code, in the same database transaction. The wallet of the owner shows an open code, also after the other login logged out, and the owner can cancel it. | `CashOutApiTest`, `WebAppTest` |
| A stolen login | A user can send and cash out at most 50,000 pesos a day, over all their accounts. | `DailyLimitTest`, `ConcurrentTransferTest` |
| A login that fills the database with accounts | A user can have at most 100 accounts. | `AccountApiTest` |
| A lost phone | The user can log out any device, or all others by changing the password. The token stops working at once. | `SessionApiTest`, `WebAppTest` |
| Forged or expired tokens | Tokens are signed, and expire after 30 minutes. | `AccessTokenTest` |
| Injected scripts that steal a token | Names are shown as text, and the browser only runs scripts from this app. | `WebAppTest`, `WebPageTest` |
| A note that runs as a formula in the recipient's spreadsheet | Text in a statement that starts like a formula is marked as plain text, also after a semicolon, where some spreadsheets start a new cell. | `CsvTest`, `StatementApiTest` |
| Half a statement that looks complete | A download that fails halfway is broken off, and the web page does not save it. | `StatementDownloadTest`, `WebAppTest` |
| A cash-in for the wrong amount or person | The agent can take it back for 15 minutes, once, if the money is still there. | `CashInApiTest`, `ConcurrentTransferTest` |
| A request for money that is paid twice, or after it was cancelled | The request is closed in the same database transaction as the transfer. Only an open request can be paid. | `MoneyRequestApiTest`, `WebAppTest` |
| Someone who floods people with requests for money | A user can send 20 requests a day, and 5 to the same person. | `MoneyRequestApiTest`, `WebAppTest` |
| Someone who keeps asking the same person for money | The person who is asked can block them. That declines their open requests in the same database transaction, and new ones are never shown. A request that arrives at the same moment waits for the block. | `MoneyRequestApiTest`, `WebAppTest` |
| Seeing or answering a request between other people | Only the person who was asked can pay or decline, and only the person who asked can cancel. | `MoneyRequestApiTest` |
| A cash-out that the customer did not agree to | The agent needs a code from the customer. It works once, for 10 minutes. Each customer has 5 attempts in 15 minutes, counted from the first one, and a new code gives no new attempts. | `CashOutApiTest`, `WebAppTest` |
| An agent who says that a code did not work, and keeps the cash | The customer's page shows when the code was used, and how much cash is due. | `CashOutApiTest`, `WebAppTest` |
| An agent whose cash does not match the records | The counter shows what the agent received and paid out today, or on one of the 6 days before, to count the drawer against. | `CounterApiTest`, `WebAppTest` |
| A balance changed by hand | Every night, all balances are compared with their entries. A mismatch is logged and counted. | `LedgerCheckTest` |
| Money appearing or disappearing | The entries of each transaction must sum to zero. PostgreSQL checks this at commit. | `LedgerIntegrityTest` |
| Edited history | Database triggers reject updates and deletes on the ledger tables. | `LedgerIntegrityTest` |

This is what a customer sees when the reply to a payment is lost:

![The payment step after a lost reply, with a message that it is safe to try again](docs/no-reply.png)

And this is the counter, where an agent exchanges cash for wallet money and back:

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/counter-dark.png">
  <img src="docs/counter.png" alt="The counter after a cash-out: a receipt on the left page, the cash drawer of today and the latest entries on the right page">
</picture>

## What happens in a payment

Everything between "begin" and "commit" is one database transaction. If any step fails, nothing of it remains.

```mermaid
sequenceDiagram
    participant Phone
    participant App
    participant DB as PostgreSQL
    Phone->>App: POST /api/transfers with an Idempotency-Key
    App->>DB: begin
    App->>DB: insert the transaction, which claims the key
    alt the key is new
        App->>DB: lock both accounts, always in the same order
        App->>App: check owner and balance
        App->>DB: lock the user, then add up today's payments
        App->>DB: insert two entries and update both balances
        App->>DB: commit
        DB->>DB: check that the entries sum to zero
        App-->>Phone: 201 with the receipt
    else the same payment was already made
        App-->>Phone: 201 with the first receipt, no money moves
    end
```

## Data model

- `users` holds customers and cash-in agents. Passwords are stored as PBKDF2 hashes.
- `accounts` holds the owner and current balance of each account.
- `ledger_transactions` holds one row per cash-in, transfer, cash-out or reversal, with its idempotency key.
- `ledger_entries` holds the two sides of each transaction. A transfer of 100.00 is one entry of -100.00 and one of +100.00.
- `money_requests` holds who asked whom for how much, and whether it was paid, declined or cancelled. A request moves no money by itself, and expires after 7 days. If the person who was asked had blocked the other one, it is marked as withheld.
- `blocked_people` holds who does not want requests for money from whom.
- `cash_out_codes` holds a hash of each code that a customer asked for, until a day after it expires.
- `sessions` holds one row per login. A token only works while its row exists.
- `known_devices` holds a hash of the token of each device that logged in, until it was not used for 90 days.
- `login_attempts` holds the logins and wrong passwords of the last 30 days, but never the password that was typed.
- `rate_limits` counts recent login attempts, wrong current passwords, recipient lookups, requests for money, new cash-out codes and wrong cash-out codes.

The balance on `accounts` is a stored copy, so reading it does not add up the whole history. A test checks that the copy always equals the sum of the entries.

Cash needs another side too. A cash-in debits an internal clearing account, and a cash-out credits one. There are eight of them, and the API never exposes them.

## Run it

The quickest way needs only Docker. It builds the app and starts it with a database and a cash-in agent:

```bash
docker compose -f compose.demo.yaml up --build
```

To work on the code, you need JDK 21 or newer, and Docker running. The app starts its own PostgreSQL container. The two variables create the cash-in agent. The password is only needed until the agent exists.

```bash
export WALLET_AGENT_MOBILE_NUMBER=+639170000001
export WALLET_AGENT_PASSWORD=local-agent-password
./mvnw spring-boot:run
```

On Windows PowerShell:

```powershell
$env:WALLET_AGENT_MOBILE_NUMBER = '+639170000001'
$env:WALLET_AGENT_PASSWORD = 'local-agent-password'
.\mvnw.cmd spring-boot:run
```

Then open http://localhost:8080:

1. Create an account. A new wallet is empty.
2. In a second tab, log in as the agent, with the number `0917 000 0001` and the password `local-agent-password`. Cash in some money for your mobile number.
3. Go back to the first tab. The money is there. To send some of it, create a second account in another tab.

Each tab has its own login, so you can stay logged in as all three.

### API demo

On Windows, you can also see the API at work in the terminal. Leave the app running and open a second terminal in this folder. The demo registers two users, moves money between them, and shows which requests are refused:

```powershell
powershell -ExecutionPolicy Bypass -File demo.ps1
```

### Tests

Run `./mvnw test`. The tests start their own PostgreSQL container. `WebAppTest` clicks through the web page in the Chrome installed on your computer. To use Edge, add `-Dbrowser=msedge`. To skip the browser tests, add `-DexcludedGroups=browser`.

### Load test

This starts the app with an empty database and lets 50 customers pay at the same time, over HTTP. For 30 seconds they send money to random people, then for 30 seconds they cash in and out at the counter:

```bash
./mvnw test -Dtest=LoadTest
```

It prints the payments per second, the median time, the time within which 95% were answered, and the errors. Then it checks the ledger: each confirmed payment was recorded once, every balance equals its entries and what the customer counted, each transaction sums to zero, and so do all accounts together. One in ten payments is sent twice, like a phone that missed the reply does.

The test showed that cash-ins and cash-outs were slow, because each of them locked the same clearing account. With eight clearing accounts, the counter handles three times as many. Both columns were measured on the same computer with 16 processor threads, with 50 customers and without errors:

| | One clearing account | Eight, in the current version |
| --- | --- | --- |
| Cash-ins per second | 104 | 310 |
| Cash-outs per second | 104 | 310 |
| Median time of a cash-out | 251 ms | 83 ms |
| Transfers per second, which use no clearing account | 905 | 872 |

To change the load, add `-Dload.customers=100 -Dload.seconds=60`. Normal test runs and CI leave this test out. The customers, the app and the database share one computer, so compare results only with another run on the same computer.

### Settings

A customer can spend 50,000 pesos a day and ask for 10 cash-out codes in 15 minutes. To change that, set `wallet.limits.daily-transfer` and `wallet.limits.cash-out-codes`.

Tokens are signed with a random key by default, so a restart logs everyone out. To keep them valid, set `WALLET_JWT_SECRET` to the Base64 form of at least 32 random bytes.

The app itself speaks plain HTTP. For real use, put a proxy with HTTPS in front, and do not expose port 8080 directly. Then set `SERVER_REQUEST_HEADER_FORWARDED_STRATEGY=web-server`, so that the app trusts the `X-Forwarded-*` headers of the proxy and tells browsers to use only HTTPS from then on. Let the proxy use HTTP/1.1 to the app, for example with `proxy_http_version 1.1` in nginx. HTTP/1.0 can't show that a download broke off, so half a statement would look complete.

### Metrics

Prometheus can read `/actuator/prometheus`. Until you set `WALLET_METRICS_TOKEN` to a secret of at least 32 characters, nobody can. Give Prometheus the same secret:

```yaml
scrape_configs:
  - job_name: wallet-ledger
    metrics_path: /actuator/prometheus
    authorization:
      credentials: <the secret>
    static_configs:
      - targets: ['localhost:8080']
```

Besides the usual numbers of Spring Boot, such as response times, it shows:

| Metric | Counts |
| --- | --- |
| `wallet_ledger_transactions_total` | Transactions by `type`, such as `CASH_IN`. Only after the commit, and not again for a retry. |
| `wallet_payments_refused_total` | Refused payments by `reason`, such as `InsufficientFunds` or `CodeNotAccepted` |
| `wallet_ledger_mismatches` | Accounts whose balance did not match their entries last night. `NaN` until the first check, and after a check that failed. |

### Maven behind an antivirus

If Maven fails with `PKIX path building failed` on Windows, an antivirus is probably scanning HTTPS traffic. Make Java use the Windows trust store, then try again in the same PowerShell window:

```powershell
$env:MAVEN_OPTS = '-Djavax.net.ssl.trustStoreType=Windows-ROOT'
```

## API

While the app runs, http://localhost:8080/swagger-ui.html describes every request and lets you try it.

| Method | Path | Who | Purpose |
| --- | --- | --- | --- |
| POST | `/api/users` | Anyone | Register with a Philippine mobile number |
| POST | `/api/login` | Anyone | Get an access token, and a device token for later logins |
| POST | `/api/logout` | User | End this login |
| GET | `/api/me` | User | Show your profile |
| POST | `/api/me/password` | User | Change your password, log out all other devices, and end your cash-out code |
| GET | `/api/sessions` | User | List the devices where you are logged in |
| DELETE | `/api/sessions/{id}` | User | Log out one device, and end your cash-out code |
| GET | `/api/login-activity` | User | List your last 10 logins, and the last 10 wrong passwords |
| POST | `/api/accounts` | User | Open an account. You can have 100. |
| GET | `/api/accounts` | User | List your accounts |
| GET | `/api/accounts/{id}` | Owner | Show one account |
| GET | `/api/accounts/{id}/entries` | Owner | List the newest entries. Add `?before=<transactionId>` to continue after the last one you have, or `?direction=IN` or `OUT` for only one kind. |
| GET | `/api/accounts/{id}/statement?month=2026-12` | Owner | Download the entries of a month as CSV |
| POST | `/api/recipient-lookups` | User | Find the account and masked name for a mobile number |
| POST | `/api/cash-ins` | Agent | Add money to any customer account |
| POST | `/api/cash-ins/{id}/reversal` | Agent | Take back a cash-in that was wrong |
| POST | `/api/transfers` | Owner | Send money to another account, with an optional `note` |
| GET | `/api/recent-recipients` | User | List the last 5 people you sent money to in your last 200 transfers, not counting payments of requests |
| POST | `/api/money-requests` | Owner | Ask the person with a mobile number for money, with an optional `note` |
| GET | `/api/money-requests` | User | List the open requests to you, and the requests by you |
| POST | `/api/money-requests/{id}/payment` | The person who was asked | Pay a request, with a transfer |
| POST | `/api/money-requests/{id}/decline` | The person who was asked | Decline a request |
| POST | `/api/money-requests/{id}/block` | The person who was asked | Block the person who asked, and decline all their open requests to you |
| DELETE | `/api/money-requests/{id}` | The person who asked | Cancel a request |
| GET | `/api/blocked-people` | User | List the people whose requests you blocked, with masked names |
| DELETE | `/api/blocked-people/{id}` | User | Unblock someone. The `id` is the one from this list. |
| POST | `/api/cash-out-codes` | Owner | Get a code to exchange for cash |
| GET | `/api/cash-out-codes` | User | Show the amount and end of your open code, but not its digits. The answer is 204 if you have none. |
| GET | `/api/cash-out-codes/{id}` | Owner | Show whether the code was used |
| DELETE | `/api/cash-out-codes` | User | Cancel your code |
| POST | `/api/cash-outs` | Agent | Exchange the code of a customer for cash |
| GET | `/api/counter/entries` | Agent | List your newest cash-ins and cash-outs. Add `?before=<transactionId>` to continue after the last one you have. |
| GET | `/api/counter/today` | Agent | Show how much cash you received and paid out today |
| GET | `/api/counter/days/{date}` | Agent | Show the same for another day, such as `2026-12-24` |
| GET | `/api/transfer-limit` | User | Show how much you can still send or cash out today |

Send the token as `Authorization: Bearer <token>`. Cash-ins, cash-outs, reversals, transfers and requests for money also require an `Idempotency-Key` header. Use a new key for each payment or request, and the same key when you retry it.

```bash
curl -X POST localhost:8080/api/transfers \
  -H 'Authorization: Bearer <token>' \
  -H 'Idempotency-Key: 5b1f7c1e-transfer-to-ben' \
  -H 'Content-Type: application/json' \
  -d '{"fromAccountId":"<id>","toAccountId":"<id>","amount":"120.75"}'
```

A login also returns a `deviceToken`. Send it with later logins, as `"deviceTokens": ["<token>"]`, so that strangers can't lock you out.

Every response has an `X-Request-Id` header. The same id is on each log line of that request.

Business errors use the RFC 9457 problem format:

| Status | Meaning |
| --- | --- |
| 400 | Invalid input, a password that is easy to guess, a missing idempotency key, a transfer to the same account, or a request to yourself |
| 401 | Missing, invalid or expired token, or a failed login |
| 403 | Something only agents can do |
| 404 | The account, cash-in or request for money does not exist or belongs to someone else, or no account uses the mobile number |
| 409 | The mobile number is already registered, the cash-in was already reversed, or the request for money is no longer open |
| 422 | Insufficient funds, the daily limit, more than 100 accounts, a reversal after 15 minutes, a cash-out code that is not accepted, a wrong current password, or a key that was already used for a different request |
| 429 | Too many login attempts, wrong current passwords, recipient lookups, requests for money, new cash-out codes or wrong cash-out codes. `Retry-After` says how many seconds to wait. |

## Design choices

- **Row locks, not optimistic locking.** When many payments hit one account, optimistic locking makes most of them fail and retry. Row locks make them queue. A payment that waits 5 seconds for a lock gives up with a 503, and can be retried with the same key.
- **Failed transfers release their key.** The key is rolled back with the transfer. A user can top up and retry the same payment.
- **Paying a request is an ordinary transfer.** The balance check, the daily limit and the idempotency key work as always. The ledger only gets the id of the request, so that one key can't pay two requests, and a callback that closes it. It marks the transfer, because the payer only saw a masked name and must not find the mobile number among the recent recipients.
- **Asking for money has an idempotency key too.** Without it, a retry after a lost reply would leave two requests, and the other person might pay both.
- **A block is not announced.** Someone who knows that they are blocked may go on with another number. They get the same answers and the same limits as everyone else, and their request stays open until it expires or they cancel it. That is true, because nobody answered it. The database marks such a request as withheld, and does not accept that it is paid or declined. It stays withheld after the block ends, so that old requests don't all arrive at once.
- **A block starts from a request.** The person who is asked only knows a masked name, and must not find out more by blocking. The request can already be closed. Otherwise someone who always cancels at once could never be blocked.
- **Mistakes are corrected, never deleted.** A reversal is a new transaction that points to the wrong one. A unique constraint on that link makes a second reversal impossible.
- **Cash-ins and cash-outs share eight clearing accounts.** A payment locks its accounts until it commits, so with a single clearing account they would run one at a time. Each one picks an account at random, and two at once only wait for each other if they pick the same one. A reversal uses the account of its cash-in.
- **Rules live in PostgreSQL as well as Java.** A bug in the application, or a manual SQL fix, still cannot unbalance the ledger.
- **Other users' accounts look missing, not forbidden.** A 403 would confirm that the account exists.
- **Mobile numbers stay out of URLs.** URLs end up in server and proxy logs, so the recipient lookup is a POST.
- **Every request checks that the login still exists.** That costs one query per request. Without it, a stolen token would keep working until it expires.
- **The entry list continues after a transaction, not at a page number.** Page numbers shift when money arrives, so entries would show up twice.
- **A statement is sent while it is read.** A long one does not fit in memory. It is read 1,000 entries at a time, and no database connection waits for a slow download. A payment that arrives meanwhile is left out, so the balances still connect. If something fails halfway, the server breaks off the connection, and the web page does not save the file.
- **Rate limits are counted in PostgreSQL.** They hold when several servers run, and they survive a restart.
- **Metrics have their own token.** They show how much business the whole wallet does, so customers and agents can't read them. Prometheus is a program and not a user, so it gets a secret from the configuration instead of a login. The same rule covers everything under `/actuator` except the health check and its liveness and readiness probes.
- **The daily limit is per user, not per account.** A limit per account could be avoided by opening a second account. A lock on the user makes their transfers queue, so two at once cannot both use the last of the limit.
- **Light and dark theme are the same list of named colors.** A test calculates the contrast of text in both, so a new color cannot make it hard to read.
- **The web page keeps its token in `sessionStorage`.** It is sent in a header, so there is no cookie for another site to abuse (CSRF). The risk is an injected script, which the Content Security Policy blocks.
- **The web page remembers a payment before it sends it.** Otherwise a logout, also the one after 5 idle minutes, or a reload would lose the key, and paying again could pay twice. It keeps the key, the request, the masked name and the time in `sessionStorage`, under the id of the user, until the server accepts or refuses the payment or the person dismisses it. Cash-ins and requests for money work the same way. The ledger never deletes a key, so a late retry can't pay twice. But if the first try never arrived, the retry pays now, so the page shows the date and says to look at the entries first.
- **The digits of a cash-out code are only in the memory of the page.** The customer can look at an entry while they wait at the counter, and then open the code again. The page forgets the digits when the code ends or the person logs out, and never puts them in the storage of the browser. As long as it knows them, nobody is logged out for being idle, because the customer may stand in a queue. A reload loses them, so the browser asks first. Another login of the same customer sees the code without its digits.
- **The counter never stores the code of a customer.** After a lost reply and a logout, the page can only remind the agent that a cash-out may have gone through, and when. The entries tell whether it did. The code works once, so starting again can't pay out twice.
- **Paying a request and taking back a cash-in are not remembered.** The server does each of them only once, whatever the key, and the lists show whether it happened.
- **A known device has its own login attempts.** This is the idea of [device cookies](https://owasp.org/www-community/Slow_Down_Online_Guessing_Attacks_with_Device_Cookies) from OWASP. The first login on a device returns a random device token. When the page sends it with a later login, wrong passwords count for that device, and not for the mobile number. The token lets nobody in. A stolen one gives 5 more guesses in 15 minutes, and an invented one gives none.
- **The device token is kept in `localStorage`, not in a cookie.** It has to stay when the tab closes. A cookie would go along with every request, although only the login needs it. An injected script could read `localStorage`, but the Content Security Policy blocks such scripts, and the token is not a login. The page keeps the tokens of the last 5 people without saying whose they are, because others may use the same computer.
- **A normal logout keeps the device known.** Otherwise strangers could lock out everyone who logs out after use. Logging out another device forgets it, because it may be lost. Changing the password forgets all other devices, because a thief may have logged in on one.
- **Wrong passwords are recorded in the background.** There is nothing to record for an unknown number, so an answer that waited would reveal which numbers exist. Attempts above the limit are not recorded, which keeps a flood of them out of the table.
- **The Back button closes what is open before it leaves the page.** On a phone, people press Back to close something. Security and every open slip have an entry in the history of the browser, which only says how deep it is, never what it shows. A payment with an unknown result stays on the page. Forward does not open anything again, because a receipt or a form may belong to something that is already done.
- **The browser never calculates money with floating point.** Amounts arrive as strings and are handled as whole centavos in a `BigInt`.

## Known limits

- Anyone can still use up the 5 attempts of a mobile number on devices that never logged in to it. The owner then has to wait until 15 minutes after the first attempt, or use a device that did.
- A device disappears from the list on the Security page when its login expires, after 30 minutes. From then on, it is only forgotten by changing the password, or when it was not used for 90 days.
- For 15 minutes, an agent can also take back a correct cash-in without the consent of the customer, if the money is still there. The time is short so that the customer is probably still at the counter. They then see "Cash-in taken back" in their entries.
- There is no one-time PIN, so a registered mobile number is not proven to belong to the user.
- The counters in the metrics start at zero after a restart, and each server has its own. Prometheus handles both, but for exact numbers, ask the ledger.
- Registration has no limit. A script can open many wallets, and each one can look up more mobile numbers.
- Nobody is notified of a request for money. They see it the next time they open or refresh their wallet.
- Someone who was blocked can guess it, because all their open requests were declined at once and nobody answers the new ones. They can also open another wallet and ask again.
- A payment with an unknown result is forgotten when the tab closes. The browser asks before that, but the person then has to look at their entries before they pay again.
- After a logout, a payment with an unknown result stays in the memory of the tab until it is settled. The page never shows it to the next person, but someone who opens the developer tools could read its amount, note and masked name. For a request for money, that includes the mobile number of the person who was asked, because the server compares it with the first try.
- The web page uses only the first account of each user, although the API allows more.
- Pesos are the only currency.

## Credits

The fonts are [Bricolage Grotesque](https://github.com/ateliertriay/bricolage) and [Martian Mono](https://github.com/evilmartians/mono), both under the SIL Open Font License. The licenses are next to the font files.
