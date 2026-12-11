package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
