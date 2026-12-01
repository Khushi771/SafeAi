# SafeAi wallet

With JDK 17 installed, run `./mvnw spring-boot:run` from the repository root
(`mvnw.cmd spring-boot:run` on Windows). The first run downloads Maven and the project dependencies.

The service listens on `127.0.0.1:8080` and initializes `wallet.db` in the repository root.
Set `WALLET_DB_PATH` to an absolute path to use a different SQLite file.

## Wallet endpoints

| Request | JSON body | Success |
| --- | --- | --- |
| POST /accounts | none | 201 with account ID and balance |
| GET /accounts/{id} | none | 200 with account ID and balance |
| POST /accounts/{id}/deposits | `{"amountPaise":1000}` | 200 |
| POST /transfers | `{"fromAccountId":1,"toAccountId":2,"amountPaise":300}` | 200 |

Send JSON with `Content-Type: application/json`. Deposits and transfers require a
nonblank `Idempotency-Key` header. Generate one key per operation and reuse it for
retries. A matching retry returns the original outcome, including an insufficient-funds
refusal. Reusing the key for a different operation returns HTTP 409.

Run the HTTP integration tests with `./mvnw test`. Each test starts the API on
a local ephemeral port using its own temporary SQLite database.

## Extra feature: append-only wallet audit

Each successful deposit writes a credit to `wallet_audit`. A transfer writes
a debit and a credit linked by the same request key. These entries commit with
the balances and the idempotency record. Retries and refusals add no entries.
SQLite triggers reject updates and deletes. When upgrading an existing wallet,
each funded account gets an opening entry for its balance at migration time.

To trace an account, open `wallet.db` in SQLite and run:

```sql
SELECT entry_id, recorded_at, operation, request_key, delta_paise
FROM wallet_audit WHERE account_id = 1 ORDER BY entry_id;
```

## One thing I’d change

I’d add a reconciliation command that compares each stored balance with the sum
of its audit entries and reports any discrepancy.
