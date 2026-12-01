# SafeAi wallet

With JDK 17 installed, run `./mvnw spring-boot:run` from the repository root
(`mvnw.cmd spring-boot:run` on Windows). The first run downloads Maven and the project dependencies.

The service listens on `127.0.0.1:8080` and initializes `wallet.db` in the repository root.
Set `WALLET_DB_PATH` to an absolute path to use a different SQLite file.
