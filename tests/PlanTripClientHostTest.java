package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Regression check for issue #100: a validated async (native ticket) draft
 * must keep the server-issued revision, or the conversation cannot offer
 * "在地图上编辑" before the first save. The revision is the exact value the
 * server validated, never a locally invented one.
 *
 * Regression check for issue #112: once the POST is accepted, one stalled
 * status GET (read timeout well inside the 315 s whole-request budget) must
 * not end the session. The client retries the GET on the original receipt,
 * never resends the POST, and still returns the final draft with its road.
 * A real terminal status (cancelled 410, failed 502) is not retried.
 */
final class PlanTripClientHostTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "丙测试点", 120.22, 30.27);
        ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));

        String revision = "123e4567-e89b-12d3-a456-426614174000";
        var draft = PlanTripClient.parse(new JSONObject(response(revision)), selected);
        check(revision.equals(draft.revision()),
            "async draft keeps the server-validated revision for the edit entry");
        check(draft.route().stops().stream().map(stop -> stop.id).toList()
                .equals(List.of("B", "A", "C")),
            "async draft route keeps the server order");
        check(draft.legs().size() == 2 && draft.notes().equals(List.of("慢慢逛")),
            "async draft legs and notes survive parsing");

        // A revision the server did not issue in the expected shape is
        // rejected outright instead of being carried into the edit entry.
        boolean rejected = false;
        try {
            PlanTripClient.parse(new JSONObject(response("not-a-revision")), selected);
        } catch (Exception expected) {
            rejected = true;
        }
        check(rejected, "malformed revision is rejected, not edited against");

        stalledPollRecoversOnOriginalReceipt();
        terminalStatusIsNotRetried(410);
        terminalStatusIsNotRetried(502);

        System.out.println("PASS_PLAN_TRIP_CLIENT " + assertions + " assertions");
    }

    /** Issue #112: first status GET stalls past the 6 s read timeout; the
     *  retry on the same receipt must fetch the final draft and its road. */
    private static void stalledPollRecoversOnOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                // Partial 202 body, then stall past the client's 6 s read timeout.
                byte[] partial = "{\"state\":\"awaiting".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, partial.length + 32);
                exchange.getResponseBody().write(partial);
                exchange.getResponseBody().flush();
                Thread.sleep(8_000);
                exchange.close();
            } else {
                // Record only: asserting on a server thread could not fail the
                // test cleanly, it would just break this response.
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new PlanTripClient(endpoint(server), true)
                .plan(twoStops(), "慢慢逛", stage -> { });
            check(posts.get() == 1, "the POST is submitted exactly once");
            check(gets.get() == 2, "the stalled GET is retried once, got " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "polling uses the submitted receipt");
            check(draft.route().stops().stream().map(stop -> stop.id).toList()
                    .equals(List.of("A", "B")),
                "recovered draft keeps both stops");
            var road = draft.legs().get(0).road();
            check(road != null && road.seconds() == 600
                    && road.lines().size() == 2
                    && road.lines().get(0).size() == 2
                    && road.lines().get(1).size() == 2,
                "recovered draft keeps the complete multipart road");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #112: a terminal receipt status ends the session at once;
     *  it is never mistaken for a transient network fault worth retrying. */
    private static void terminalStatusIsNotRetried(int terminal) throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, terminal, "{\"error\":\"terminal\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new PlanTripClient(endpoint(server), true).plan(twoStops(), "慢慢逛", stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == terminal,
                "terminal " + terminal + " surfaces as a failure");
            check(posts.get() == 1 && gets.get() == 1,
                "terminal " + terminal + " is not retried and the POST is not resent");
        } finally {
            server.stop(0);
        }
    }

    private interface Handler { void handle(HttpExchange exchange) throws Exception; }

    private static HttpServer server(Handler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // The stalled handler must not block the retry on the same server,
        // and its threads must not keep the test JVM alive afterwards.
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/api/plan-trip", exchange -> {
            try {
                handler.handle(exchange);
            } catch (Exception stalledOrBroken) {
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private static String endpoint(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
    }

    private static void reply(HttpExchange exchange, int code, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static ItineraryRoute twoStops() {
        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        return ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
    }

    private static String roadDraft() {
        return """
            {"draft":{"status":"draft","revision":"123e4567-e89b-12d3-a456-426614174000",
             "coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false},
               {"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false}],
             "legs":[{"fromPlaceId":"A","toPlaceId":"B","mode":"walk","status":"ready",
               "durationSeconds":600,
               "geometryParts":[[[120.12,30.25],[120.15,30.26]],[[120.15,30.26],[120.17,30.26]]]}],
             "notes":[]}}
            """;
    }

    private static String response(String revision) {
        return """
            {"draft":{"status":"draft","revision":"%s","coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false},
               {"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false,"note":"早点到"},
               {"placeId":"C","name":"丙测试点","longitude":120.22,"latitude":30.27,"lockedVisited":false}],
             "legs":[
               {"fromPlaceId":"B","toPlaceId":"A","mode":"walk","status":"pending"},
               {"fromPlaceId":"A","toPlaceId":"C","mode":"taxi","status":"unavailable"}],
             "notes":["慢慢逛"]}}
            """.formatted(revision);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
