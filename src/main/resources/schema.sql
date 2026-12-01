CREATE TABLE IF NOT EXISTS accounts (
    id INTEGER PRIMARY KEY,
    balance_paise INTEGER NOT NULL DEFAULT 0 CHECK (balance_paise >= 0)
) STRICT;
@@

CREATE TABLE IF NOT EXISTS idempotency_requests (
    request_key TEXT PRIMARY KEY,
    request_fingerprint TEXT NOT NULL,
    response_status INTEGER NOT NULL,
    response_body TEXT NOT NULL
) STRICT;
@@

CREATE TABLE IF NOT EXISTS wallet_audit (
    entry_id INTEGER PRIMARY KEY,
    recorded_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    account_id INTEGER NOT NULL REFERENCES accounts(id),
    operation TEXT NOT NULL CHECK (operation IN ('opening', 'deposit', 'transfer')),
    request_key TEXT,
    delta_paise INTEGER NOT NULL CHECK (delta_paise <> 0),
    CHECK ((operation = 'opening') = (request_key IS NULL)),
    CHECK (operation = 'transfer' OR delta_paise > 0),
    UNIQUE (request_key, account_id)
) STRICT;
@@

CREATE INDEX IF NOT EXISTS wallet_audit_account_history
ON wallet_audit (account_id, entry_id);
@@

-- Preserve the starting point for accounts funded before auditing was added.
INSERT INTO wallet_audit (account_id, operation, delta_paise)
SELECT id, 'opening', balance_paise FROM accounts
WHERE balance_paise > 0
  AND NOT EXISTS (SELECT 1 FROM wallet_audit WHERE account_id = accounts.id);
@@

CREATE TRIGGER IF NOT EXISTS wallet_audit_no_update BEFORE UPDATE ON wallet_audit
BEGIN
    SELECT RAISE(ABORT, 'Wallet audit entries are append-only');
END;
@@

CREATE TRIGGER IF NOT EXISTS wallet_audit_no_delete BEFORE DELETE ON wallet_audit
BEGIN
    SELECT RAISE(ABORT, 'Wallet audit entries are append-only');
END;
@@
