package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Regression check for receipt polling lifetime: when the owning Activity is
 * destroyed, its {@code active} supplier turns false and {@code await} must stop
 * polling instead of running to the 5m15s deadline holding the dead instance.
 * The recreated instance resumes the same receipt without resending the POST.
 */
final class AsyncMapDraftHostTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) posts.incrementAndGet();
            else gets.incrementAndGet();
            byte[] body = "{\"state\":\"awaiting_reply\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "1");
            exchange.sendResponseHeaders(202, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            OvsaClient client = OvsaClient.forMapDraft(endpoint, true);
            var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            AsyncMapDraft request = new AsyncMapDraft(selected, "慢慢逛");

            AtomicBoolean alive = new AtomicBoolean(true);
            AtomicReference<MapDraftWire.Reply> reply = new AtomicReference<>();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread polling = new Thread(() -> {
                try {
                    reply.set(request.await(client, alive::get, progress -> { }));
                } catch (Throwable error) {
                    failure.set(error);
                }
            });
            polling.start();
            long deadline = System.currentTimeMillis() + 10_000;
            while (gets.get() < 1 && System.currentTimeMillis() < deadline) Thread.sleep(25);
            check(posts.get() == 1 && gets.get() >= 1, "receipt submitted once and polling");

            // The owning Activity is destroyed: polling must wind down promptly.
            alive.set(false);
            polling.join(5_000);
            check(!polling.isAlive(), "polling stops after the owner is destroyed");
            check(failure.get() == null, "stopping is not an error: " + failure.get());
            check(reply.get() == null, "no reply is delivered to the destroyed owner");
            int settled = gets.get();
            Thread.sleep(2_200);
            check(gets.get() == settled, "no further receipt GETs after destruction");
            check(posts.get() == 1, "the POST is never resent");
        } finally {
            server.stop(0);
        }
        // Issue #126: a stopped (or finally failed) native task ends the
        // receipt with its own classification, never as a damaged reply,
        // and is not retried as a transient network fault.
        // Issue #402: the last poll GET is sent before the total wait
        // deadline but its reply arrives after it. The late draft must
        // not be delivered as this round's normal completion, and the
        // original POST must not be resubmitted.
        // Issue #480: one truncated 202 waiting body on the legacy
        // receipt must not abandon an accepted ticket (#168 fixed the
        // new PlanTripClient; MapDraftWire still parsed strictly).
        truncatedWaitingBodyRepollsSameReceipt();
        // A damaged final 200 draft stays terminal, never repolled.
        damagedFinalDraftStaysTerminal();
        // Issue #479: legacy async entry, gateway forwarded the POST
        // and the backend registered the receipt, but the reply path
        // returned a bare 503 (no Connector error body). That is not
        // a definite rejection: poll the original receipt within the
        // same deadline, submitting exactly once. An explicit error
        // body stays terminal and is never polled.
        uncertainSubmitClassification();
        bareGatewaySubmitPollsOriginalReceipt();
        explicitSubmitRejectionStaysTerminal();
        lateReplyPastTotalDeadlineIsNotDelivered();
        gatewayTransientGetRetriesSameReceipt();
        // Issue #654: rotation near the total deadline, after the
        // submit's 3s hint and the first poll's 1s hint were both
        // already waited out, must not re-wait the submit hint and
        // time out without polling a receipt that can now answer.
        resumeDoesNotRewaitConsumedHints();
        // #787: completion survives overlapping owners, in either order.
        for (int late : new int[]{202, 503, 404}) overlappingPoll(200, late);
        for (int early : new int[]{202, 503}) overlappingPoll(early, 200);
        terminalReceiptClassifies("plan_trip_stopped", OvsaClient.Problem.STOPPED);
        terminalReceiptClassifies("plan_trip_failed", OvsaClient.Problem.UNAVAILABLE);
        System.out.println("PASS_ASYNC_MAP_DRAFT " + assertions + " assertions");
    }

    private static void terminalReceiptClassifies(String code, OvsaClient.Problem expected)
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            if (post) posts.incrementAndGet(); else gets.incrementAndGet();
            byte[] body = (post ? "{\"state\":\"awaiting_reply\"}"
                : "{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "1");
            exchange.sendResponseHeaders(post ? 202 : 502, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            OvsaClient.Failure failure = null;
            try {
                new AsyncMapDraft(selected, "慢慢逛").await(
                    OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            } catch (OvsaClient.Failure caught) {
                failure = caught;
            }
            check(failure != null && failure.status == 502 && failure.problem == expected,
                code + " classifies as " + expected + ", got "
                    + (failure == null ? "no failure" : failure.problem + "/" + failure.status));
            check(posts.get() == 1 && gets.get() == 1,
                code + " is terminal: one POST, one GET, no retry");
        } finally {
            server.stop(0);
        }
    }

    private static void lateReplyPastTotalDeadlineIsNotDelivered() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            if (post) posts.incrementAndGet();
            else {
                gets.incrementAndGet();
                try { Thread.sleep(900); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = (post ? "{\"state\":\"awaiting_reply\"}"
                : "{\"draft\":{\"status\":\"draft\",\"revision\":\"r1\","
                    + "\"coordinateSystem\":\"GCJ-02\",\"stops\":["
                    + "{\"placeId\":\"A\",\"name\":\"\u7532\u6d4b\u8bd5\u70b9\",\"longitude\":120.12,\"latitude\":30.25,\"lockedVisited\":false},"
                    + "{\"placeId\":\"B\",\"name\":\"\u4e59\u6d4b\u8bd5\u70b9\",\"longitude\":120.17,\"latitude\":30.26,\"lockedVisited\":false}],"
                    + "\"legs\":[{\"fromPlaceId\":\"A\",\"toPlaceId\":\"B\",\"mode\":\"walk\",\"status\":\"pending\"}],\"notes\":[]}}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "1");
            exchange.sendResponseHeaders(post ? 202 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "\u7532\u6d4b\u8bd5\u70b9", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "\u4e59\u6d4b\u8bd5\u70b9", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            AsyncMapDraft request = new AsyncMapDraft(selected, "\u6162\u6162\u901b");
            // Shorten only the fixture's total deadline: POST is immediate,
            // the 1s pause ends before 1550ms, the GET reply lands ~1900ms.
            java.lang.reflect.Field deadline =
                AsyncMapDraft.class.getDeclaredField("deadline");
            deadline.setAccessible(true);
            deadline.setLong(request, System.nanoTime() + 1_550_000_000L);
            long started = System.currentTimeMillis();
            OvsaClient.Failure failure = null;
            MapDraftWire.Reply reply = null;
            try {
                reply = request.await(OvsaClient.forMapDraft(endpoint, true),
                    () -> true, progress -> { });
            } catch (OvsaClient.Failure caught) {
                failure = caught;
            }
            long elapsed = System.currentTimeMillis() - started;
            check(reply == null, "late reply past the total deadline is not delivered");
            check(failure != null && failure.problem == OvsaClient.Problem.TIMED_OUT,
                "expiry surfaces as TIMED_OUT, got "
                    + (failure == null ? "no failure" : failure.problem));
            check(elapsed < 2_500, "wait ends near the deadline, took " + elapsed + "ms");
            check(posts.get() == 1 && gets.get() == 1,
                "one POST and one GET, never resubmitted: posts=" + posts.get()
                    + " gets=" + gets.get());
        } finally {
            server.stop(0);
        }
    }

    // Issue #465: the legacy receipt entry must survive one bare
    // gateway 503 on the status GET (the gateway's own
    // service_unavailable body, not a terminal receipt outcome) and
    // keep polling the same receipt, never resending the POST --
    // mirroring the plan-trip entry (#151/#397).
    private static void gatewayTransientGetRetriesSameReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            int status;
            String text;
            if (post) {
                posts.incrementAndGet();
                status = 202;
                text = "{\"state\":\"awaiting_reply\"}";
            } else if (gets.incrementAndGet() == 1) {
                status = 503;
                text = "{\"error\":\"service_unavailable\"}";
            } else {
                status = 200;
                text = "{\"draft\":{\"status\":\"draft\",\"revision\":\"r1\","
                    + "\"coordinateSystem\":\"GCJ-02\",\"stops\":["
                    + "{\"placeId\":\"A\",\"name\":\"\u7532\u6d4b\u8bd5\u70b9\",\"longitude\":120.12,\"latitude\":30.25,\"lockedVisited\":false},"
                    + "{\"placeId\":\"B\",\"name\":\"\u4e59\u6d4b\u8bd5\u70b9\",\"longitude\":120.17,\"latitude\":30.26,\"lockedVisited\":false}],"
                    + "\"legs\":[{\"fromPlaceId\":\"A\",\"toPlaceId\":\"B\",\"mode\":\"walk\",\"status\":\"pending\"}],\"notes\":[]}}";
            }
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "1");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "\u7532\u6d4b\u8bd5\u70b9", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "\u4e59\u6d4b\u8bd5\u70b9", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            MapDraftWire.Reply reply = new AsyncMapDraft(selected, "\u6162\u6162\u901b").await(
                OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            check(reply != null, "draft survives one gateway 503 on the receipt GET");
            check(posts.get() == 1 && gets.get() == 2,
                "same receipt polled again, POST never resent: posts=" + posts.get()
                    + " gets=" + gets.get());
        } finally {
            server.stop(0);
        }
    }

    private static void truncatedWaitingBodyRepollsSameReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            int get = post ? 0 : gets.incrementAndGet();
            if (post) posts.incrementAndGet();
            // POST accepted; first poll's 202 waiting body is truncated,
            // second is a complete waiting body, third the final draft.
            String text;
            int code;
            if (post || get == 2) { text = "{\"state\":\"awaiting_reply\"}"; code = 202; }
            else if (get == 1) { text = "{\"state\":\"await"; code = 202; }
            else {
                text = "{\"draft\":{\"status\":\"draft\",\"revision\":\"r1\","
                    + "\"coordinateSystem\":\"GCJ-02\",\"stops\":["
                    + "{\"placeId\":\"A\",\"name\":\"甲测试点\",\"longitude\":120.12,\"latitude\":30.25,\"lockedVisited\":false},"
                    + "{\"placeId\":\"B\",\"name\":\"乙测试点\",\"longitude\":120.17,\"latitude\":30.26,\"lockedVisited\":false}],"
                    + "\"legs\":[{\"fromPlaceId\":\"A\",\"toPlaceId\":\"B\",\"mode\":\"walk\",\"status\":\"pending\"}],\"notes\":[]}}";
                code = 200;
            }
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "1");
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            MapDraftWire.Reply reply = new AsyncMapDraft(selected, "慢慢逛").await(
                OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            check(reply != null && reply.route.stops().size() == 2,
                "truncated 202 waiting body still delivers the same draft");
            check(posts.get() == 1, "never resubmits: posts=" + posts.get());
            check(gets.get() == 3, "repolls the same receipt: gets=" + gets.get());
        } finally {
            server.stop(0);
        }
    }

    private static void damagedFinalDraftStaysTerminal() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            if (post) posts.incrementAndGet(); else gets.incrementAndGet();
            byte[] body = (post ? "{\"state\":\"awaiting_reply\"}" : "{\"draft\":")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "1");
            exchange.sendResponseHeaders(post ? 202 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            OvsaClient.Failure failure = null;
            try {
                new AsyncMapDraft(selected, "慢慢逛").await(
                    OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            } catch (OvsaClient.Failure caught) {
                failure = caught;
            }
            check(failure != null && failure.problem == OvsaClient.Problem.INVALID_REPLY,
                "damaged 200 draft is INVALID_REPLY, got "
                    + (failure == null ? "no failure" : failure.problem));
            check(posts.get() == 1 && gets.get() == 1,
                "damaged 200 is terminal: posts=" + posts.get() + " gets=" + gets.get());
        } finally {
            server.stop(0);
        }
    }

    private static void uncertainSubmitClassification() {
        check(AsyncMapDraft.uncertainSubmit(
                new OvsaClient.Failure(OvsaClient.Problem.UNAVAILABLE, 503)),
            "bare 503 submit is uncertain, poll the receipt");
        check(AsyncMapDraft.uncertainSubmit(
                new OvsaClient.Failure(OvsaClient.Problem.INVALID_REPLY, 502)),
            "bare 502 submit is uncertain, poll the receipt");
        check(AsyncMapDraft.uncertainSubmit(
                new OvsaClient.Failure(OvsaClient.Problem.TIMED_OUT, 504)),
            "bare 504 submit is uncertain, poll the receipt");
        check(!AsyncMapDraft.uncertainSubmit(new OvsaClient.Failure(
                OvsaClient.Problem.UNAVAILABLE, 503, true)),
            "explicit 503 error body stays terminal");
        check(!AsyncMapDraft.uncertainSubmit(
                new OvsaClient.Failure(OvsaClient.Problem.INVALID_REQUEST, 400)),
            "definite 400 rejection stays terminal");
        check(!AsyncMapDraft.uncertainSubmit(new OvsaClient.Failure(
                OvsaClient.Problem.STOPPED, 502, true)),
            "stopped task stays terminal");
        check(!AsyncMapDraft.uncertainSubmit(new OvsaClient.Failure(
                OvsaClient.Problem.PLAN_UNAVAILABLE, 502, true)),
            "explicit cannot-plan stays terminal");
    }

    private static void bareGatewaySubmitPollsOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            if (post) posts.incrementAndGet(); else gets.incrementAndGet();
            // POST: receipt registered behind the gateway, reply path
            // fails bare. GET on the same receipt serves the draft.
            byte[] body = (post ? "Service Unavailable"
                : "{\"draft\":{\"status\":\"draft\",\"revision\":\"r1\","
                    + "\"coordinateSystem\":\"GCJ-02\",\"stops\":["
                    + "{\"placeId\":\"A\",\"name\":\"\u7532\u6d4b\u8bd5\u70b9\",\"longitude\":120.12,\"latitude\":30.25,\"lockedVisited\":false},"
                    + "{\"placeId\":\"B\",\"name\":\"\u4e59\u6d4b\u8bd5\u70b9\",\"longitude\":120.17,\"latitude\":30.26,\"lockedVisited\":false}],"
                    + "\"legs\":[{\"fromPlaceId\":\"A\",\"toPlaceId\":\"B\",\"mode\":\"walk\",\"status\":\"pending\"}],\"notes\":[]}}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type",
                post ? "text/plain" : "application/json");
            exchange.sendResponseHeaders(post ? 503 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "\u7532\u6d4b\u8bd5\u70b9", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "\u4e59\u6d4b\u8bd5\u70b9", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            MapDraftWire.Reply reply = new AsyncMapDraft(selected, "\u6162\u6162\u901b").await(
                OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            check(reply != null, "bare 503 on submit still delivers the draft via the receipt");
            check(posts.get() == 1 && gets.get() == 1,
                "exactly one POST and one receipt GET: posts=" + posts.get()
                    + " gets=" + gets.get());
        } finally {
            server.stop(0);
        }
    }

    private static void explicitSubmitRejectionStaysTerminal() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) posts.incrementAndGet();
            else gets.incrementAndGet();
            byte[] body = "{\"error\":\"connector_pipe_failed\"}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "\u7532\u6d4b\u8bd5\u70b9", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "\u4e59\u6d4b\u8bd5\u70b9", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            OvsaClient.Failure failure = null;
            try {
                new AsyncMapDraft(selected, "\u6162\u6162\u901b").await(
                    OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            } catch (OvsaClient.Failure caught) {
                failure = caught;
            }
            check(failure != null && failure.problem == OvsaClient.Problem.UNAVAILABLE,
                "explicit 503 rejection surfaces as UNAVAILABLE, got "
                    + (failure == null ? "no failure" : failure.problem));
            check(posts.get() == 1 && gets.get() == 0,
                "explicit rejection is never polled: posts=" + posts.get()
                    + " gets=" + gets.get());
        } finally {
            server.stop(0);
        }
    }

    private static void resumeDoesNotRewaitConsumedHints() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            int get = post ? 0 : gets.incrementAndGet();
            if (post) posts.incrementAndGet();
            // Submit hint 3s, first poll hint 1s, then the draft.
            String text;
            int code;
            if (post || get == 1) { text = "{\"state\":\"awaiting_reply\"}"; code = 202; }
            else {
                text = "{\"draft\":{\"status\":\"draft\",\"revision\":\"r1\","
                    + "\"coordinateSystem\":\"GCJ-02\",\"stops\":["
                    + "{\"placeId\":\"A\",\"name\":\"甲测试点\",\"longitude\":120.12,\"latitude\":30.25,\"lockedVisited\":false},"
                    + "{\"placeId\":\"B\",\"name\":\"乙测试点\",\"longitude\":120.17,\"latitude\":30.26,\"lockedVisited\":false}],"
                    + "\"legs\":[{\"fromPlaceId\":\"A\",\"toPlaceId\":\"B\",\"mode\":\"walk\",\"status\":\"pending\"}],\"notes\":[]}}";
                code = 200;
            }
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", post ? "3" : "1");
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
            var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
            ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            AsyncMapDraft request = new AsyncMapDraft(selected, "慢慢逛");
            // Shorten only the fixture's total budget to 6.2s: the 3s
            // submit hint plus the 1s poll hint end near 4s, leaving
            // about 2s -- less than re-waiting the submit hint.
            java.lang.reflect.Field deadline =
                AsyncMapDraft.class.getDeclaredField("deadline");
            deadline.setAccessible(true);
            deadline.setLong(request, System.nanoTime() + 6_200_000_000L);
            long started = System.currentTimeMillis();
            AtomicBoolean alive = new AtomicBoolean(true);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread first = new Thread(() -> {
                try {
                    request.await(OvsaClient.forMapDraft(endpoint, true),
                        alive::get, progress -> { });
                } catch (Throwable error) {
                    failure.set(error);
                }
            });
            first.start();
            long waitUntil = System.currentTimeMillis() + 10_000;
            while (gets.get() < 1 && System.currentTimeMillis() < waitUntil)
                Thread.sleep(25);
            check(posts.get() == 1 && gets.get() == 1,
                "issue 654: submitted once and polled once before rotation");
            // Rotation during the 1s poll hint: the first owner winds
            // down after that hint, the recreated owner resumes the
            // same receipt with ~2s of the total budget left.
            alive.set(false);
            first.join(5_000);
            check(!first.isAlive() && failure.get() == null,
                "issue 654: first owner stops without error: " + failure.get());
            MapDraftWire.Reply reply = request.await(
                OvsaClient.forMapDraft(endpoint, true), () -> true, progress -> { });
            long elapsed = System.currentTimeMillis() - started;
            check(reply != null,
                "issue 654: resumed receipt delivers the draft instead of "
                    + "re-waiting the consumed submit hint into timeout");
            check(posts.get() == 1 && gets.get() == 2,
                "issue 654: one POST, resumed poll is the second GET: posts="
                    + posts.get() + " gets=" + gets.get());
            check(elapsed < 6_200,
                "issue 654: total deadline not extended, took " + elapsed + "ms");
        } finally {
            server.stop(0);
        }
    }

    // First GET held until the second owner has read its own response.
    // Both pages leave before the late 202 (#787). For errors, keep the
    // late reader alive. With a late 200, wake the active waiting reader.
    private static void overlappingPoll(int early, int late) throws Exception {
        AtomicInteger posts = new AtomicInteger(), gets = new AtomicInteger();
        AtomicBoolean firstAlive = new AtomicBoolean(true);
        AtomicBoolean secondAlive = new AtomicBoolean(true);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(pool);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            int get = post ? 0 : gets.incrementAndGet();
            int status;
            if (post) {
                posts.incrementAndGet();
                status = 202;
            } else if (get == 1) {
                entered.countDown();
                try { status = release.await(5, TimeUnit.SECONDS) ? late : 500; }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); status = 500; }
            } else if (get == 2) {
                secondAlive.set(late == 200);
                status = early;
            } else status = 404; // The receipt is gone; do not ask for it again.
            String body = switch (status) {
                case 202 -> "{\"state\":\"awaiting_reply\"}";
                case 200 -> """
                    {"draft":{"status":"draft","revision":"saved","coordinateSystem":"GCJ-02",
                    "stops":[{"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false},
                             {"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false}],
                    "legs":[{"fromPlaceId":"A","toPlaceId":"B","mode":"walk","status":"pending"}],"notes":[]}}
                    """;
                default -> "{\"error\":\"service_unavailable\"}";
            };
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            // A completed peer must wake a waiting owner, not just
            // prevent another GET after the entire hint expires.
            exchange.getResponseHeaders().set("Retry-After", get == 2 ? "15" : "1");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
            var selected = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            var request = new AsyncMapDraft(selected, "慢慢逛");
            var client = OvsaClient.forMapDraft("http://127.0.0.1:"
                + server.getAddress().getPort() + "/api/plan-trip", true);
            var first = pool.submit(() -> request.await(client, firstAlive::get, p -> { }));
            check(entered.await(6, TimeUnit.SECONDS), "first GET arrived");
            firstAlive.set(late == 503 || late == 404);
            var second = pool.submit(() -> request.await(client, secondAlive::get, p -> {
                if (gets.get() == 2) release.countDown();
            }));
            var secondReply = second.get(5, TimeUnit.SECONDS);
            release.countDown();
            var firstReply = first.get(5, TimeUnit.SECONDS);
            var restored = request.await(client, () -> true, p -> { });
            check(restored != null && "saved".equals(restored.revision), "draft survives late " + late);
            check(firstReply == (firstAlive.get() ? restored : null), "first owner: " + late);
            check(secondReply == (secondAlive.get() ? restored : null), "second owner: " + late);
            check(posts.get() == 1 && gets.get() == 2, "no extra requests after late " + late);
        } finally {
            release.countDown();
            server.stop(0);
            pool.shutdownNow();
        }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
