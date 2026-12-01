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
