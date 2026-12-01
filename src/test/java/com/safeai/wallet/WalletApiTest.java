package com.safeai.wallet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WalletApiTest {
    @TempDir Path directory;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();
    private ServletWebServerApplicationContext app;
    private String baseUrl;
    private long sender;
    private long recipient;

    private void startServer() {
        app = (ServletWebServerApplicationContext) new SpringApplicationBuilder(WalletApplication.class)
                .run("--server.port=0", "--spring.datasource.url=jdbc:sqlite:" + directory.resolve("wallet.db"));
        baseUrl = "http://127.0.0.1:" + app.getWebServer().getPort();
    }

    @BeforeEach
    void setUp() throws Exception {
        startServer();
        sender = createAccount();
        recipient = createAccount();
        deposit(1000, "initial");
    }

    @AfterEach
    void stopServer() {
        if (app != null) app.close();
    }

    @Test
    void auditTracksOnlyCommittedMovements() throws Exception {
        deposit(1000, "initial");
        var paid = transfer(300, "payment");
        assertEquals(200, paid.statusCode());
        assertReplay(paid, transfer(300, "payment"));
        assertEquals(409, transfer(900, "refused").statusCode());
        var db = app.getBean(JdbcTemplate.class);
        assertEquals(List.of(1000L, -300L, 300L), db.queryForList(
                "SELECT delta_paise FROM wallet_audit ORDER BY entry_id", Long.class));
        assertEquals(List.of(sender, recipient), db.queryForList(
                "SELECT account_id FROM wallet_audit WHERE request_key = 'payment' ORDER BY entry_id", Long.class));
        assertThrows(DataAccessException.class, () -> db.update("UPDATE wallet_audit SET delta_paise = 1"));
        assertThrows(DataAccessException.class, () -> db.update("DELETE FROM wallet_audit"));
        assertBalances(700, 300);
    }

    @Test
    void transfersMoney() throws Exception {
        assertEquals(200, transfer(300, "payment").statusCode());
        assertBalances(700, 300);
    }

    @Test
    void insufficientFundsRefusalSurvivesTopUp() throws Exception {
        var refused = transfer(1200, "payment");
        assertEquals(409, refused.statusCode());
        assertBalances(1000, 0);
        deposit(500, "top-up");
        assertReplay(refused, transfer(1200, "payment"));
        assertBalances(1500, 0);
    }

    @Test
    void changingAmountWithSameKeyIsAConflict() throws Exception {
        assertEquals(200, transfer(300, "payment").statusCode());
        assertEquals(409, transfer(200, "payment").statusCode());
        assertBalances(700, 300);
    }

    @Test
    void concurrentRetriesDebitOnce() throws Exception {
        var replies = race("payment", "payment");
        assertEquals(200, replies.get(0).statusCode());
        assertReplay(replies.get(0), replies.get(1));
        assertBalances(300, 700);
    }

    @Test
    void concurrentPaymentsCannotOverdraw() throws Exception {
        var replies = race("first", "second");
        assertEquals(List.of(200, 409), replies.stream().map(HttpResponse::statusCode).sorted().toList());
        assertBalances(300, 700);
    }

    @Test
    void restartPreservesBalancesAndCompletedRequest() throws Exception {
        var completed = transfer(300, "payment");
        assertEquals(200, completed.statusCode());
        app.close();
        startServer();
        assertBalances(700, 300);
        assertReplay(completed, transfer(300, "payment"));
        assertBalances(700, 300);
    }

    private List<HttpResponse<String>> race(String firstKey, String secondKey) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        try {
            var first = pool.submit(() -> waitAndTransfer(start, firstKey));
            var second = pool.submit(() -> waitAndTransfer(start, secondKey));
            return List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private HttpResponse<String> waitAndTransfer(CyclicBarrier start, String key) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return transfer(700, key);
    }

    private static void assertReplay(HttpResponse<String> original, HttpResponse<String> replay) {
        assertEquals(original.statusCode(), replay.statusCode());
        assertEquals(original.body(), replay.body());
    }

    private void assertBalances(long expectedSender, long expectedRecipient) throws Exception {
        assertEquals(expectedSender, balance(sender));
        assertEquals(expectedRecipient, balance(recipient));
    }

    private long balance(long id) throws Exception {
        var response = send(HttpRequest.newBuilder(URI.create(baseUrl + "/accounts/" + id)).GET());
        return field(response, 200, "balancePaise");
    }

    private long createAccount() throws Exception {
        return field(post("/accounts", null, Map.of()), 201, "id");
    }

    private long field(HttpResponse<String> response, int status, String name) throws Exception {
        assertEquals(status, response.statusCode(), response.body());
        JsonNode body = json.readTree(response.body());
        return body.required(name).longValue();
    }

    private void deposit(long amount, String key) throws Exception {
        var response = post("/accounts/" + sender + "/deposits", key, Map.of("amountPaise", amount));
        assertEquals(200, response.statusCode(), response.body());
    }

    private HttpResponse<String> transfer(long amount, String key) throws Exception {
        return post("/transfers", key, Map.of("fromAccountId", sender, "toAccountId", recipient, "amountPaise", amount));
    }

    private HttpResponse<String> post(String path, String key, Map<String, Long> body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Content-Type", "application/json");
        if (key != null) request.header("Idempotency-Key", key);
        return send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
