# Wallet Ledger

The backend of an e-wallet: open accounts, cash in, and send pesos to another user. The interesting part is what happens when things go wrong. Two transfers race for the same balance, a phone loses signal and retries, or a bug tries to edit history.

Built with Java 21, Spring Boot 4, Spring Data JPA, PostgreSQL 18, Flyway and Testcontainers.

## How it protects money

| Risk | Protection | Proven by |
| --- | --- | --- |
| Rounding errors | Amounts are whole centavos in a `long`. JSON amounts are strings. | `MoneyTest` |
| Spending the same balance twice | Both account rows are locked before the balance is checked. | `ConcurrentTransferTest` |
| Deadlock when A pays B while B pays A | Rows are always locked in the same order. | `ConcurrentTransferTest` |
| A retry that pays twice | The `Idempotency-Key` header is claimed in the same database transaction as the transfer. | `ConcurrentTransferTest`, `LedgerApiTest` |
| Money appearing or disappearing | The entries of each transaction must sum to zero. PostgreSQL checks this at commit. | `LedgerIntegrityTest` |
| Edited history | Database triggers reject updates and deletes on the ledger tables. | `LedgerIntegrityTest` |

## Data model

- `accounts` holds each owner and the current balance.
- `ledger_transactions` holds one row per cash-in or transfer, with its idempotency key.
- `ledger_entries` holds the two sides of each transaction. A transfer of 100.00 is one entry of -100.00 and one of +100.00.

The balance on `accounts` is a stored copy, so reading it does not add up the whole history. A test checks that the copy always equals the sum of the entries.

Cash-ins need another side too, so they debit an internal "Cash-in clearing" account. The API never exposes that account.

## Run it

You need JDK 21 or newer, and Docker running. The app starts its own PostgreSQL container.

```bash
./mvnw spring-boot:run
```

On Windows, use `mvnw.cmd` in place of `./mvnw`. To run the tests:

```bash
./mvnw test
```

If Maven fails with `PKIX path building failed` on Windows, an antivirus is probably scanning HTTPS traffic. Make Java use the Windows trust store, then try again in the same PowerShell window:

```powershell
$env:MAVEN_OPTS = '-Djavax.net.ssl.trustStoreType=Windows-ROOT'
```

## API

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/accounts` | Open an account |
| GET | `/api/accounts/{id}` | Show the owner and balance |
| GET | `/api/accounts/{id}/entries?page=0&size=20` | List entries, newest first |
| POST | `/api/cash-ins` | Add money to an account |
| POST | `/api/transfers` | Send money to another account |

Cash-ins and transfers require an `Idempotency-Key` header. Use a new key for each payment, and the same key when you retry it.

```bash
curl -X POST localhost:8080/api/transfers \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 5b1f7c1e-transfer-to-ben' \
  -d '{"fromAccountId":"<id>","toAccountId":"<id>","amount":"120.75"}'
```

Errors use the RFC 9457 problem format:

| Status | Meaning |
| --- | --- |
| 400 | Invalid input, a missing idempotency key, or a transfer to the same account |
| 404 | The account does not exist |
| 422 | Insufficient funds, or a key that was already used for a different request |

## Design choices

- **Row locks, not optimistic locking.** When many payments hit one account, optimistic locking makes most of them fail and retry. Row locks make them queue.
- **Failed transfers release their key.** The key is rolled back with the transfer. A user can top up and retry the same payment.
- **Rules live in PostgreSQL as well as Java.** A bug in the application, or a manual SQL fix, still cannot unbalance the ledger.

## Known limits

- There is no login or authorization yet. Anyone who can reach the API can move any money, so do not expose it to the internet.
- Every cash-in locks the same clearing account, so cash-ins run one at a time. At high volume, that account would be split into several.
- Pesos are the only currency.
