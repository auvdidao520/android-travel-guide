package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Local HTTP differential: the waiting header and a valid draft are distinct (#826). */
final class AsyncMapDraftRetryAfterHostTest {
    private static final String WAITING = "{\"state\":\"awaiting_reply\"}";
    private static final String REVISION = "12345678-1234-4321-aaaa-123456789abc";
    private static final String DRAFT = """
        {"draft":{"status":"draft","revision":"12345678-1234-4321-aaaa-123456789abc",
        "coordinateSystem":"GCJ-02","stops":[
        {"placeId":"A","name":"甲站","longitude":120.12,"latitude":30.25,"lockedVisited":false},
        {"placeId":"B","name":"乙站","longitude":120.17,"latitude":30.26,"lockedVisited":false}],
        "legs":[{"fromPlaceId":"A","toPlaceId":"B","mode":"walk","status":"pending"}],"notes":[]}}
        """;
    private static final String JSON = "application/json";
    private static final String TEXT = "text/plain";
    private static final ItineraryRoute ROUTE = ItineraryRoute.ordered(
        List.of(new ItineraryRoute.Stop("A", "甲站", 120.12, 30.25),
            new ItineraryRoute.Stop("B", "乙站", 120.17, 30.26)), List.of("A", "B"));

    private record Response(int status, String type, String retryAfter, String body) {}
    private record Scenario(String name, boolean post, Response response, int minMs,
                            int maxMs, OvsaClient.Problem terminal) {}
    interface Planner { String await(String endpoint, ItineraryRoute route) throws Exception; }

    public static void main(String[] args) throws Exception {
        matrix("legacy", false, (endpoint, route) -> new AsyncMapDraft(route, "慢慢逛")
            .await(OvsaClient.forMapDraft(endpoint, true), () -> true, p -> {}).revision);
        headersOnRejected202();
    }

    static void matrix(String mode, boolean newer, Planner planner) throws Exception {
        // Main and branches carrying #799 accept different numeric widths.
        // The rejected body must not change what this exact parser accepts.
        int largeWait = OvsaClient.retryAfterMs("1000000", 0, 0);
        int largeMin = largeWait == 0 ? 1_800 : largeWait - 150;
        int largeMax = largeWait == 0 ? 4_400 : 0;
        var cases = List.of(
            new Scenario("POST JSON", true, new Response(202, JSON, "5", WAITING), 4_850, 0, null),
            new Scenario("POST wrong media", true, new Response(202, TEXT, "5", DRAFT), 4_850, 0, null),
            new Scenario("GET JSON", false, new Response(202, JSON, "5", WAITING), 4_850, 0, null),
            new Scenario("GET wrong media", false, new Response(202, TEXT, "5", DRAFT), 4_850, 0, null),
            new Scenario("POST missing header", true, new Response(202, TEXT, null, DRAFT),
                newer ? 1_800 : 0, newer ? 4_400 : 1_500, null),
            new Scenario("GET invalid header", false, new Response(202, TEXT, "invalid", DRAFT), 1_800, 4_400, null),
            new Scenario("GET large header with JSON", false, new Response(202, JSON, "1000000", WAITING), largeMin, largeMax, null),
            new Scenario("GET large header with wrong media", false, new Response(202, TEXT, "1000000", DRAFT), largeMin, largeMax, null),
            new Scenario("POST bare 503 stays uncertain", true, new Response(503, JSON, "5", "{}"), 0, 0, null),
            new Scenario("GET cancelled", false, new Response(410, JSON, "5", "{\"error\":\"trip_receipt_cancelled\"}"),
                0, 0, OvsaClient.Problem.CANCELLED),
            new Scenario("GET stopped", false, new Response(502, JSON, "5", "{\"error\":\"plan_trip_stopped\"}"),
                0, 0, OvsaClient.Problem.STOPPED),
            new Scenario("POST unauthorized", true, new Response(401, TEXT, "5", "{}"),
                0, 0, OvsaClient.Problem.HTTP_ERROR),
            new Scenario("GET bad final media", false, new Response(200, TEXT, "5", DRAFT),
                0, 0, OvsaClient.Problem.INVALID_REPLY));
        var workers = Executors.newFixedThreadPool(6);
        int failures = 0;
        try {
            var runs = new ArrayList<java.util.concurrent.Future<String>>();
            for (var scenario : cases) runs.add(workers.submit(() -> exercise(scenario, planner)));
            for (var run : runs) {
                try { System.out.println(mode + " " + run.get(20, TimeUnit.SECONDS)); }
                catch (java.util.concurrent.ExecutionException failure) {
                    failures++;
                    System.out.println(mode + " expected check failed: " + failure.getCause());
                }
            }
        } finally { workers.shutdownNow(); }
        System.out.println(mode + " matrix " + (cases.size() - failures) + "/" + cases.size());
        check(failures == 0, mode + ": " + failures + " cases failed");
    }

    private static String exercise(Scenario scenario, Planner planner) throws Exception {
        var posts = new AtomicInteger();
        var gets = new AtomicInteger();
        var receipt = new AtomicReference<String>();
        var sameReceipt = new AtomicBoolean(true);
        var sentAt = new AtomicLong();
        var nextAt = new AtomicLong();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", x -> {
            x.getRequestBody().readAllBytes();
            String token = x.getRequestHeaders().getFirst("Authorization");
            boolean post = "POST".equals(x.getRequestMethod());
            int getNumber = 0;
            if (post) { posts.incrementAndGet(); receipt.set(token); }
            else {
                getNumber = gets.incrementAndGet();
                if (token == null || !Objects.equals(receipt.get(), token)) sameReceipt.set(false);
            }
            boolean targeted = scenario.post() ? post : getNumber == 1;
            if (targeted) {
                sentAt.set(System.nanoTime());
                send(x, scenario.response());
            } else if (post) send(x, new Response(202, JSON, "1", WAITING));
            else {
                nextAt.set(System.nanoTime());
                send(x, new Response(200, JSON, null, DRAFT));
            }
        });
        server.start();
        try {
            try {
                String delivered = planner.await(endpoint(server), ROUTE);
                check(scenario.terminal() == null && REVISION.equals(delivered), scenario.name() + ": wrong final reply");
            } catch (OvsaClient.Failure failure) {
                check(failure.problem == scenario.terminal() && failure.status == scenario.response().status(),
                    scenario.name() + ": unexpected " + failure.problem + "/" + failure.status);
            }
            int expectedGets = scenario.terminal() != null ? (scenario.post() ? 0 : 1) : (scenario.post() ? 1 : 2);
            check(posts.get() == 1 && gets.get() == expectedGets && receipt.get() != null && sameReceipt.get(),
                scenario.name() + ": wrong request counts/receipt " + posts + "/" + gets);
            String trace = scenario.name() + " POST=" + posts + " GET=" + gets + " sameReceipt=" + sameReceipt;
            if (scenario.terminal() == null) {
                long ms = TimeUnit.NANOSECONDS.toMillis(nextAt.get() - sentAt.get());
                trace += " wait=" + ms + "ms";
                check(ms >= scenario.minMs() && (scenario.maxMs() == 0 || ms <= scenario.maxMs()), trace);
            }
            return trace;
        } finally { server.stop(0); }
    }

    private static void headersOnRejected202() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var retry = new AtomicReference<String>();
        server.createContext("/api/plan-trip", x -> {
            x.getRequestBody().readAllBytes();
            send(x, new Response(202, null, retry.get(), DRAFT));
        });
        server.start();
        try {
            var client = OvsaClient.forMapDraft(endpoint(server), true);
            long next = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(5).toEpochSecond();
            String date = ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(next), ZoneOffset.UTC)
                .format(DateTimeFormatter.RFC_1123_DATE_TIME);
            for (String header : new String[]{"999999", "1000000", "0", null, date}) {
                retry.set(header);
                try {
                    client.beginDraftReceipt(ROUTE, "慢慢逛", "a".repeat(43));
                    throw new AssertionError("bad representation accepted");
                } catch (OvsaClient.Failure rejected) {
                    check(rejected.problem == OvsaClient.Problem.INVALID_REPLY && rejected.status == 202,
                        "the body is still rejected as a representation");
                    int delay = rejected.retryAfterMs;
                    boolean correct = date.equals(header) ? delay >= 3_000 && delay <= 6_000
                        : delay == OvsaClient.retryAfterMs(header, 0, 0);
                    check(correct, "shared parser on rejected 202: " + header + " -> " + delay);
                    System.out.println("rejected 202 header=" + header + " hint=" + delay + "ms");
                }
            }
        } finally { server.stop(0); }
    }

    private static String endpoint(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
    }

    private static void send(HttpExchange exchange, Response response) throws IOException {
        try {
            if (response.type() != null) exchange.getResponseHeaders().set("Content-Type", response.type());
            if (response.retryAfter() != null)
                exchange.getResponseHeaders().set("Retry-After", response.retryAfter());
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
        } finally { exchange.close(); }
    }

    private static void check(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
}
