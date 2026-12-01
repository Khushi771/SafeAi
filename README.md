# SafeAi Wallet API

A local REST API for creating accounts, depositing funds, transferring money, and reading balances. Amounts are stored as integer paise (100 paise = ₹1). The service uses Java 17, Spring Boot, Spring JDBC, and SQLite.

## Run locally

Install JDK 17, then run this command from the repository root. The Maven Wrapper downloads Maven and the project dependencies on the first run.

```sh
./mvnw spring-boot:run
```

The API listens at `http://127.0.0.1:8080`. On Windows, use `mvnw.cmd` in place of `./mvnw`. The service creates `wallet.db` in the repository root and reopens it on startup. To use a different file, set `WALLET_DB_PATH` to its absolute path.

## Try a transfer and retry it

With the service running, paste this example into a second terminal with a POSIX-compatible shell, curl, and jq. It creates two fresh accounts, deposits 1,000 paise, then submits the same 300-paise transfer twice.

```sh
base=http://127.0.0.1:8080
sender=$(curl -fsS -X POST "$base/accounts" | jq -er '.id')
recipient=$(curl -fsS -X POST "$base/accounts" | jq -er '.id')

curl -fsS "$base/accounts/$sender/deposits" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: demo-deposit-$sender" \
  -d '{"amountPaise":1000}'

for attempt in 1 2; do
  curl -fsS "$base/transfers" \
    -H 'Content-Type: application/json' \
    -H "Idempotency-Key: demo-transfer-$sender" \
    -d "{\"fromAccountId\":$sender,\"toAccountId\":$recipient,\"amountPaise\":300}"
done

curl -fsS "$base/accounts/$sender" | jq '.balancePaise'
curl -fsS "$base/accounts/$recipient" | jq '.balancePaise'
```

The final two requests return **700** and **300** paise. Both transfer attempts return the original success response, and only one debit appears in the audit history.

## API reference

| Method and path | JSON body | Success |
| --- | --- | --- |
| `POST /accounts` | Empty | `201` with `id` and `balancePaise` |
| `GET /accounts/{id}` | Empty | `200` with `id` and `balancePaise` |
| `POST /accounts/{id}/deposits` | `{"amountPaise":1000}` | `200` with a confirmation message |
| `POST /transfers` | `{"fromAccountId":1,"toAccountId":2,"amountPaise":300}` | `200` with a confirmation message |

Deposits and transfers require a positive integer amount and a nonblank `Idempotency-Key` header. Use a fresh key per operation and send the same key and payload for retries. Invalid input returns `400`, a missing account returns `404`, and insufficient funds, balance overflow, or a key reused for a different operation returns `409`.

## Transaction guarantees

SQLite acquires the write lock before the service checks the request key. For a new transfer, the service debits the sender only if the balance covers the amount. The debit, credit, audit entries, and saved response commit in one transaction. Concurrent requests with different keys therefore see the funds available after the preceding write.

A matching retry returns the saved status and message, including after a restart. An insufficient-funds refusal is saved too, so topping up the sender and replaying the old key still returns the original refusal.

## Extra feature — append-only audit history

Each successful deposit adds one credit to `wallet_audit`. A transfer adds a debit and a credit linked by their request key. Retries and refusals add no movements. SQLite triggers reject updates and deletes. When upgrading an older database, each previously funded account with a positive balance receives an opening entry.

To trace account 1, run this query against `wallet.db`:

```sql
SELECT entry_id, recorded_at, operation, request_key, delta_paise
FROM wallet_audit
WHERE account_id = 1
ORDER BY entry_id;
```

## Run the tests

```sh
./mvnw test
```

The [integration suite](src/test/java/com/safeai/wallet/WalletApiTest.java) starts a local HTTP server and uses a separate temporary SQLite file per test. It covers successful and refused transfers, key conflicts, concurrent retries, competing debits, restart persistence, and audit history.

## One thing I’d change

I’d add a reconciliation command that compares each account’s stored balance with the sum of its audit entries and reports discrepancies. That would make the audit history useful for routine integrity checks as well as investigating individual transfers.
