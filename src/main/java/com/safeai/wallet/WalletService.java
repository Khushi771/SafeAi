package com.safeai.wallet;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class WalletService {
    private final JdbcTemplate db;

    WalletService(JdbcTemplate db) {
        this.db = db;
    }

    ObjectNode create() {
        return db.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id, balance_paise",
                (row, index) -> accountJson(row.getLong(1), row.getLong(2)));
    }

    Optional<ObjectNode> account(long id) {
        return findBalance(id).map(balance -> accountJson(id, balance));
    }

    private Optional<Long> findBalance(long id) {
        return db.queryForList("SELECT balance_paise FROM accounts WHERE id = ?", Long.class, id)
                .stream().findFirst();
    }

    private static ObjectNode accountJson(long id, long balance) {
        return JsonNodeFactory.instance.objectNode().put("id", id).put("balancePaise", balance);
    }

    private static ObjectNode outcome(int status, String message) {
        return JsonNodeFactory.instance.objectNode().put("status", status).put("message", message);
    }

    @Transactional
    public ObjectNode deposit(String key, long id, long amount) {
        return applyOnce(key, "deposit/" + id + "/" + amount, () -> {
            ObjectNode check = checkCredit(id, amount);
            if (check != null) return check;
            credit(id, amount);
            recordMovement(key, "deposit", id, amount);
            return outcome(200, "Deposit completed");
        });
    }

    @Transactional
    public ObjectNode transfer(String key, long from, long to, long amount) {
        return applyOnce(key, "transfer/" + from + "/" + to + "/" + amount, () -> {
            if (findBalance(from).isEmpty()) {
                return missingAccount();
            }
            ObjectNode check = checkCredit(to, amount);
            if (check != null) return check;
            int debited = db.update("""
                    UPDATE accounts SET balance_paise = balance_paise - ?
                    WHERE id = ? AND balance_paise >= ?
                    """, amount, from, amount);
            if (debited == 0) {
                return outcome(409, "Insufficient funds");
            }
            credit(to, amount);
            recordMovement(key, "transfer", from, -amount);
            recordMovement(key, "transfer", to, amount);
            return outcome(200, "Transfer completed");
        });
    }

    private ObjectNode checkCredit(long id, long amount) {
        Optional<Long> balance = findBalance(id);
        if (balance.isEmpty()) return missingAccount();
        if (balance.get() > Long.MAX_VALUE - amount) {
            return outcome(409, "Balance limit exceeded");
        }
        return null;
    }

    private static ObjectNode missingAccount() {
        return outcome(404, "Account not found");
    }

    private void credit(long id, long amount) {
        db.update("UPDATE accounts SET balance_paise = balance_paise + ? WHERE id = ?", amount, id);
    }

    private void recordMovement(String key, String operation, long accountId, long delta) {
        db.update("""
                INSERT INTO wallet_audit (request_key, operation, account_id, delta_paise)
                VALUES (?, ?, ?, ?)
                """, key, operation, accountId, delta);
    }

    private ObjectNode applyOnce(String key, String fingerprint, Supplier<ObjectNode> operation) {
        // SQLite's IMMEDIATE transaction acquires the write lock before this lookup.
        var saved = db.query("""
                SELECT request_fingerprint, response_status, response_body
                FROM idempotency_requests WHERE request_key = ?
                """, (row, index) -> fingerprint.equals(row.getString("request_fingerprint"))
                        ? outcome(row.getInt("response_status"), row.getString("response_body"))
                        : outcome(409, "Idempotency key already used for a different request"), key);
        if (!saved.isEmpty()) {
            return saved.get(0);
        }
        ObjectNode result = operation.get();
        db.update("""
                INSERT INTO idempotency_requests (request_key, request_fingerprint, response_status, response_body)
                VALUES (?, ?, ?, ?)
                """, key, fingerprint, result.get("status").intValue(), result.get("message").textValue());
        return result;
    }
}
