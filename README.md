# Wallet Ledger

The backend of an e-wallet: register, cash in, and send pesos to another user. The interesting part is what happens when things go wrong. Two transfers race for the same balance, a phone loses signal and retries, or someone tries to spend another user's money.

Built with Java 21, Spring Boot 4, Spring Security, Spring Data JPA, PostgreSQL 18, Flyway and Testcontainers.

## How it protects money

| Risk | Protection | Proven by |
| --- | --- | --- |
| Rounding errors | Amounts are whole centavos in a `long`. JSON amounts are strings. | `MoneyTest` |
| Spending the same balance twice | Both account rows are locked before the balance is checked. | `ConcurrentTransferTest` |
| Deadlock when A pays B while B pays A | Rows are always locked in the same order. | `ConcurrentTransferTest` |
| A retry that pays twice | The `Idempotency-Key` header is claimed in the same database transaction as the transfer. | `ConcurrentTransferTest`, `LedgerApiTest` |
| Spending or viewing another user's money | Every request is checked against the owner of the account. | `LedgerApiTest`, `AccountApiTest` |
| Users creating money for themselves | Only an agent can cash in, and nobody can become an agent through the API. | `LedgerApiTest` |
| Forged or expired tokens | Tokens are signed, and expire after 30 minutes. | `AccessTokenTest` |
| Money appearing or disappearing | The entries of each transaction must sum to zero. PostgreSQL checks this at commit. | `LedgerIntegrityTest` |
| Edited history | Database triggers reject updates and deletes on the ledger tables. | `LedgerIntegrityTest` |

## Data model

- `users` holds customers and cash-in agents. Passwords are stored as PBKDF2 hashes.
- `accounts` holds the owner and current balance of each account.
- `ledger_transactions` holds one row per cash-in or transfer, with its idempotency key.
- `ledger_entries` holds the two sides of each transaction. A transfer of 100.00 is one entry of -100.00 and one of +100.00.

The balance on `accounts` is a stored copy, so reading it does not add up the whole history. A test checks that the copy always equals the sum of the entries.

Cash-ins need another side too, so they debit an internal "cash-in clearing" account. The API never exposes that account.

## Run it

You need JDK 21 or newer, and Docker running. The app starts its own PostgreSQL container. The two variables create the cash-in agent.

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

To see it work on Windows, leave the app running and open a second terminal in this folder. The demo registers two users, moves money between them, and shows which requests are refused:

```powershell
powershell -ExecutionPolicy Bypass -File demo.ps1
```

To run the tests, use `./mvnw test`.

Tokens are signed with a random key by default, so a restart logs everyone out. To keep them valid, set `WALLET_JWT_SECRET` to the Base64 form of at least 32 random bytes.

If Maven fails with `PKIX path building failed` on Windows, an antivirus is probably scanning HTTPS traffic. Make Java use the Windows trust store, then try again in the same PowerShell window:

```powershell
$env:MAVEN_OPTS = '-Djavax.net.ssl.trustStoreType=Windows-ROOT'
```

## API

| Method | Path | Who | Purpose |
| --- | --- | --- | --- |
| POST | `/api/users` | Anyone | Register with a Philippine mobile number |
| POST | `/api/login` | Anyone | Get an access token |
| POST | `/api/accounts` | User | Open an account |
| GET | `/api/accounts` | User | List your accounts |
| GET | `/api/accounts/{id}` | Owner | Show one account |
| GET | `/api/accounts/{id}/entries?page=0&size=20` | Owner | List entries, newest first |
| POST | `/api/cash-ins` | Agent | Add money to any customer account |
| POST | `/api/transfers` | Owner | Send money to another account |

Send the token as `Authorization: Bearer <token>`. Cash-ins and transfers also require an `Idempotency-Key` header. Use a new key for each payment, and the same key when you retry it.

```bash
curl -X POST localhost:8080/api/transfers \
  -H 'Authorization: Bearer <token>' \
  -H 'Idempotency-Key: 5b1f7c1e-transfer-to-ben' \
  -H 'Content-Type: application/json' \
  -d '{"fromAccountId":"<id>","toAccountId":"<id>","amount":"120.75"}'
```

Business errors use the RFC 9457 problem format:

| Status | Meaning |
| --- | --- |
| 400 | Invalid input, a missing idempotency key, or a transfer to the same account |
| 401 | Missing, invalid or expired token, or a failed login |
| 403 | A cash-in by someone who is not an agent |
| 404 | The account does not exist, or belongs to someone else |
| 409 | The mobile number is already registered |
| 422 | Insufficient funds, or a key that was already used for a different request |

## Design choices

- **Row locks, not optimistic locking.** When many payments hit one account, optimistic locking makes most of them fail and retry. Row locks make them queue.
- **Failed transfers release their key.** The key is rolled back with the transfer. A user can top up and retry the same payment.
- **Rules live in PostgreSQL as well as Java.** A bug in the application, or a manual SQL fix, still cannot unbalance the ledger.
- **Other users' accounts look missing, not forbidden.** A 403 would confirm that the account exists.

## Known limits

- Login attempts are not rate limited, and tokens cannot be revoked before they expire.
- There is no one-time PIN, so a registered mobile number is not proven to belong to the user.
- Every cash-in locks the same clearing account, so cash-ins run one at a time. At high volume, that account would be split into several.
- Pesos are the only currency.
