package com.safeai.wallet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class WalletController {
    private final WalletService wallet;

    WalletController(WalletService wallet) {
        this.wallet = wallet;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    ObjectNode create() {
        return wallet.create();
    }

    @GetMapping("/accounts/{id}")
    ObjectNode balance(@PathVariable long id) {
        return wallet.account(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    @PostMapping("/accounts/{id}/deposits")
    ResponseEntity<ObjectNode> deposit(@PathVariable long id, @RequestHeader("Idempotency-Key") String key,
                              @RequestBody ObjectNode request) {
        long amount = amount(request, key);
        return response(wallet.deposit(key, id, amount));
    }

    @PostMapping("/transfers")
    ResponseEntity<ObjectNode> transfer(@RequestHeader("Idempotency-Key") String key, @RequestBody ObjectNode request) {
        long amount = amount(request, key);
        long from = integer(request, "fromAccountId");
        long to = integer(request, "toAccountId");
        if (from == to) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose two different accounts");
        }
        return response(wallet.transfer(key, from, to, amount));
    }

    private static long amount(ObjectNode request, String key) {
        long amount = integer(request, "amountPaise");
        if (key.isBlank() || amount <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A key and a positive amount in paise are required");
        }
        return amount;
    }

    private static long integer(ObjectNode request, String field) {
        JsonNode value = request.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be a 64-bit integer");
        }
        return value.longValue();
    }

    private static ResponseEntity<ObjectNode> response(ObjectNode outcome) {
        int status = outcome.get("status").intValue();
        return ResponseEntity.status(status).body(outcome.retain("message"));
    }
}
