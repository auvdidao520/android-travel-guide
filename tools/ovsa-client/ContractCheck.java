package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class ContractCheck {
    private static final List<OvsaClient.Poi> SAMPLE = List.of(
        new OvsaClient.Poi("B0-AZS:8", "西湖"),
        new OvsaClient.Poi("B0_Al-08", "灵隐寺"),
        new OvsaClient.Poi("poi:longjing.village", "龙井村")
    );
    private static final String PREF = "下午出发，少走路";
    private static final String PENDING = "{\"state\":\"awaiting_reply\"}";
    private static final String VALID_RESPONSE = """
        {"stops":[{"placeId":"B0_Al-08","arrival":"09:00","departure":"10:00"},
                  {"placeId":"B0-AZS:8","arrival":"10:30","departure":"11:00"},
                  {"placeId":"poi:longjing.village","arrival":"11:30","departure":"12:30"}],
         "legs":[{"fromPlaceId":"B0_Al-08","toPlaceId":"B0-AZS:8","mode":"publicTransit","minutes":25},
                 {"fromPlaceId":"B0-AZS:8","toPlaceId":"poi:longjing.village","mode":"walk","minutes":25}],
         "tips":["现场确认景点开放时间"]}
        """;

    public static void main(String[] args) throws Exception {
        // For cross-checking the Node bridge using the same native client contract.
        if (args.length == 1 || args.length == 2) {
            OvsaClient client = OvsaClient.forDemo(args[0], true);
            checkPlan(args.length == 1 ? client.plan(SAMPLE) : client.plan(SAMPLE, PREF));
            System.out.println("Native Java client -> Node bridge contract OK (fixture reply)");
            return;
        }

        checkNativeMilestones();
        expectArgument(() -> OvsaClient.forDemo("http://127.0.0.1:8789/api/itinerary", false));
        for (String url : List.of("http://example.org/api/itinerary", "http://127.0.0.1.example.org/api/itinerary",
                "http://someone@localhost/api/itinerary", "http://localhost/api/itinerary?next=anything",
                "http://localhost/api/itinerary#frag", "http://localhost:70000/api/itinerary",
                "http://localhost:0/api/itinerary", "http://localhost/path")) {
            expectArgument(() -> OvsaClient.forDemo(url, true));
        }
        expectArgument(() -> OvsaClient.forHttps("http://localhost/api/itinerary"));
        OvsaClient.forHttps("https://planner.example.org/api/itinerary");
        OvsaClient.forDemo("http://10.0.2.2:8789/api/itinerary", true);
        expectArgument(() -> new OvsaClient.Poi(" B0-unchanged", "bad id"));
        expectArgument(() -> new OvsaClient.Poi("poi:x", "line\nbreak"));

        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>("application/json; charset=utf-8");
        AtomicReference<byte[]> response = new AtomicReference<>(VALID_RESPONSE.getBytes(StandardCharsets.UTF_8));
        AtomicInteger status = new AtomicInteger(200);
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger redirects = new AtomicInteger();
        AtomicReference<CountDownLatch> stall = new AtomicReference<>();
        AtomicReference<Boolean> chunked = new AtomicReference<>(false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/itinerary", exchange -> {
            requests.incrementAndGet();
            try {
                require("POST".equals(exchange.getRequestMethod()), "must POST");
                require(exchange.getRequestHeaders().getFirst("Content-Type").startsWith("application/json"), "JSON request");
                body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CountDownLatch hold = stall.get();
                if (hold != null) hold.await(2, TimeUnit.SECONDS);
                if (status.get() == 307) exchange.getResponseHeaders().set("Location", "/must-not-follow");
                send(exchange, status.get(), contentType.get(), response.get(), chunked.get());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                exchange.close();
            }
        });
        server.createContext("/must-not-follow", exchange -> {
            redirects.incrementAndGet();
            send(exchange, 200, "application/json", response.get(), false);
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/itinerary";
            OvsaClient client = OvsaClient.forDemo(endpoint, true);
            checkPlan(client.plan(SAMPLE));
            JSONObject sent = new JSONObject(body.get());
            require(sent.length() == 1 && !sent.has("preferences"), "unchanged legacy envelope");
            require(SAMPLE.get(0).id.equals(sent.getJSONArray("places").getJSONObject(0).getString("id")), "preserve raw POI id");
            require("西湖".equals(sent.getJSONArray("places").getJSONObject(0).getString("name")), "UTF-8 name");
            checkPlan(client.plan(SAMPLE, PREF));
            require(PREF.equals(new JSONObject(body.get()).getString("preferences")), "preserve preference");
            expectFailure(OvsaClient.Problem.INVALID_REQUEST, 0, () -> client.plan(List.of(SAMPLE.get(0), SAMPLE.get(0), SAMPLE.get(2))));
            expectFailure(OvsaClient.Problem.INVALID_REQUEST, 0, () -> client.plan(SAMPLE, "长".repeat(121)));
            require(requests.get() == 2, "invalid requests did not dispatch");

            for (int code : new int[]{400, 413, 415, 429, 502, 503, 504, 307}) {
                status.set(code);
                OvsaClient.Problem expected = code < 400 ? OvsaClient.Problem.HTTP_ERROR
                    : code == 429 ? OvsaClient.Problem.BUSY
                    : code == 502 ? OvsaClient.Problem.INVALID_REPLY
                    : code == 503 ? OvsaClient.Problem.UNAVAILABLE
                    : code == 504 ? OvsaClient.Problem.TIMED_OUT : OvsaClient.Problem.INVALID_REQUEST;
                expectFailure(expected, code, () -> client.plan(SAMPLE));
            }
            require(redirects.get() == 0, "never follow redirects");
            require(requests.get() == 10, "never retry automatically");

            status.set(200);
            contentType.set("text/plain");
            expectFailure(OvsaClient.Problem.INVALID_REPLY, 200, () -> client.plan(SAMPLE));
            contentType.set("application/json");

            for (String bad : List.of(
                VALID_RESPONSE.replace("\"B0-AZS:8\"", "\"unselected\""),
                VALID_RESPONSE.replace("\"minutes\":25", "\"minutes\":31"),
                VALID_RESPONSE.replace("\"minutes\":25", "\"minutes\":\"25\""),
                VALID_RESPONSE.replace("\"09:00\"", "\"24:00\""),
                VALID_RESPONSE.replace("\"walk\"", "\"jet\""),
                VALID_RESPONSE + "trailing",
                "{",
                "[".repeat(8000) + "]".repeat(8000))) {
                response.set(bad.getBytes(StandardCharsets.UTF_8));
                expectFailure(OvsaClient.Problem.INVALID_REPLY, 200, () -> client.plan(SAMPLE));
            }
            response.set(new byte[]{(byte) 0xc3, (byte) 0x28});
            expectFailure(OvsaClient.Problem.INVALID_REPLY, 200, () -> client.plan(SAMPLE));
            byte[] huge = new byte[16_385];
            Arrays.fill(huge, (byte) ' ');
            response.set(huge);
            expectFailure(OvsaClient.Problem.INVALID_REPLY, 200, () -> client.plan(SAMPLE));
            chunked.set(true);
            expectFailure(OvsaClient.Problem.INVALID_REPLY, 200, () -> client.plan(SAMPLE));

            CountDownLatch hold = new CountDownLatch(1);
            stall.set(hold);
            OvsaClient fastTimeout = new OvsaClient(endpoint, true, 500, 100, 500);
            try {
                expectFailure(OvsaClient.Problem.TIMED_OUT, 0, () -> fastTimeout.plan(SAMPLE));
            } finally {
                hold.countDown();
            }
        } finally {
            server.stop(0);
        }
        checkMapDraft();
        System.out.println("PASS: endpoints, POI and preference, response validation, max size, timeout, status and redirect, map draft");
    }

    /** Map-draft contract: ready/unavailable legs, stop notes, leg modes, endpoint URL policy. */
    private static void checkMapDraft() throws Exception {
        // forMapDraft http/https x debug/release, including scheme case.
        OvsaClient.forMapDraft("http://127.0.0.1:9096/api/plan-trip", true);
        OvsaClient.forMapDraft("HTTP://127.0.0.1:9096/api/plan-trip", true);
        OvsaClient.forMapDraft("https://planner.example.org/api/plan-trip", true);
        OvsaClient.forMapDraft("https://planner.example.org/api/plan-trip", false);
        expectArgument(() -> OvsaClient.forMapDraft("http://127.0.0.1:9096/api/plan-trip", false));
        expectArgument(() -> OvsaClient.forMapDraft("HTTP://127.0.0.1:9096/api/plan-trip", false));
        expectArgument(() -> OvsaClient.forMapDraft("http://example.org/api/plan-trip", true));
        expectArgument(() -> OvsaClient.forMapDraft("https://planner.example.org/api/itinerary", false));

        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "丙测试点", 120.22, 30.27);
        ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));
        String readyLeg = "{\"fromPlaceId\":\"B\",\"toPlaceId\":\"A\",\"mode\":\"walk\",\"status\":\"ready\""
            + ",\"geometry\":[[120.17,30.26],[120.145,30.255],[120.12,30.25]],\"durationSeconds\":1500}";
        String draft = """
            {"draft":{"status":"draft","revision":"rev-1","coordinateSystem":"GCJ-02",
             "stops":[{"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false},
                      {"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false,"note":"先看湖边"},
                      {"placeId":"C","name":"丙测试点","longitude":120.22,"latitude":30.27,"lockedVisited":false}],
             "legs":[%s,
                     {"fromPlaceId":"A","toPlaceId":"C","mode":"taxi","status":"unavailable"}],
             "notes":["带水"]}}
            """.formatted(readyLeg);
        MapDraftWire.Reply reply = MapDraftWire.parse(draft, selected);
        require(reply.route.stops().get(0).id.equals("B"), "draft order wins");
        require(reply.stopNotes.size() == 3 && reply.stopNotes.get(0) == null
            && "先看湖边".equals(reply.stopNotes.get(1)) && reply.stopNotes.get(2) == null,
            "per-stop notes retained in route order");
        require(reply.legs.size() == 2 && "walk".equals(reply.legs.get(0).mode)
            && "ready".equals(reply.legs.get(0).status)
            && reply.legs.get(0).durationSeconds == 1500
            && reply.legs.get(0).geometry.size() == 3
            && reply.legs.get(0).geometry.get(1)[0] == 120.145
            && reply.legs.get(0).geometry.get(1)[1] == 30.255,
            "ready leg geometry and duration retained");
        require("taxi".equals(reply.legs.get(1).mode)
            && "unavailable".equals(reply.legs.get(1).status)
            && reply.legs.get(1).geometry == null && reply.legs.get(1).durationSeconds == 0,
            "unavailable leg mode retained without road evidence");

        // Pending legs keep working exactly as before.
        MapDraftWire.Reply pending = MapDraftWire.parse(
            draft.replace(readyLeg, "{\"fromPlaceId\":\"B\",\"toPlaceId\":\"A\",\"mode\":\"publicTransit\",\"status\":\"pending\"}"),
            selected);
        require("pending".equals(pending.legs.get(0).status)
            && "publicTransit".equals(pending.legs.get(0).mode), "pending leg accepted");

        for (String bad : List.of(
                // ready without its road evidence, or with invalid evidence
                draft.replace(",\"geometry\":[[120.17,30.26],[120.145,30.255],[120.12,30.25]],\"durationSeconds\":1500", ""),
                draft.replace("\"durationSeconds\":1500", "\"durationSeconds\":0"),
                draft.replace("\"durationSeconds\":1500", "\"durationSeconds\":1.5"),
                draft.replace("\"durationSeconds\":1500", "\"durationSeconds\":\"1500\""),
                draft.replace("[[120.17,30.26],[120.145,30.255],[120.12,30.25]]", "[[120.17,30.26]]"),
                draft.replace("[120.145,30.255]", "[190.145,30.255]"),
                draft.replace("[120.145,30.255]", "[120.145,30.255,7]"),
                draft.replace("[120.145,30.255]", "\"120.145,30.255\""),
                // road evidence smuggled onto a non-ready leg, unknown status/mode
                draft.replace("\"status\":\"unavailable\"", "\"status\":\"unavailable\",\"geometry\":[[120.12,30.25],[120.22,30.27]],\"durationSeconds\":600"),
                draft.replace("\"status\":\"unavailable\"", "\"status\":\"done\""),
                draft.replace("\"mode\":\"taxi\"", "\"mode\":\"jet\""))) {
            expectFailure(OvsaClient.Problem.INVALID_REPLY, 200, () -> MapDraftWire.parse(bad, selected));
        }

    }

    private static void checkNativeMilestones() throws Exception {
        var route = ItineraryRoute.ordered(List.of(new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25)), List.of("A"));
        var rawHeader = new AtomicReference<>("t42 created");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/plan-trip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("x-travel-native-task", "t99 started");
            send(exchange, 202, "application/json", PENDING.getBytes(StandardCharsets.UTF_8), false);
        });
        server.createContext("/api/plan-trip/status", exchange -> {
            if (rawHeader.get() != null) exchange.getResponseHeaders().set("x-travel-native-task", rawHeader.get());
            exchange.getResponseHeaders().set("Retry-After", "3");
            send(exchange, 202, "application/json", PENDING.getBytes(StandardCharsets.UTF_8), false);
        });
        server.start();
        try {
            OvsaClient client = OvsaClient.forMapDraft(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip", true);
            String receipt = "A".repeat(43);
            require(client.beginDraftReceipt(route, "测试", receipt).nativeTask == null, "POST cannot publish a milestone");
            var pending = client.checkDraftReceipt(route, receipt);
            require(pending.waitMs == 3000 && pending.nativeTask != null
                && "t42".equals(pending.nativeTask.id) && pending.nativeTask.stage == MapDraftWire.Stage.CREATED,
                "valid GET does not replace the retry interval");
            var created = pending.nativeTask;
            for (String value : Arrays.asList(null, "t42 waiting", "t42 created started", "t1234567 started", "t42  started", "t42, started")) {
                rawHeader.set(value);
                var ignored = client.checkDraftReceipt(route, receipt);
                require(ignored.nativeTask == null && ignored.reply == null && ignored.waitMs == 3000,
                    "legacy or invalid header keeps the valid pending response");
                require(MapDraftWire.NativeTask.advance(created, ignored.nativeTask) == created, "missing status does not erase progress");
            }
            rawHeader.set("t43 started");
            require(MapDraftWire.NativeTask.advance(created, client.checkDraftReceipt(route, receipt).nativeTask) == created,
                "another task cannot replace the bound task");
            rawHeader.set("t42 started");
            var started = MapDraftWire.NativeTask.advance(created, client.checkDraftReceipt(route, receipt).nativeTask);
            require(started.stage == MapDraftWire.Stage.STARTED && "t42".equals(started.id), "same task advances");
            require(MapDraftWire.NativeTask.advance(started, created) == started, "late queued reply cannot roll back a started task");
            require(MapDraftWire.NativeTask.advance(started, client.checkDraftReceipt(route, receipt).nativeTask) == started,
                "duplicate milestones make no change");
        } finally {
            server.stop(0);
        }
    }

    private static void checkPlan(OvsaClient.Plan plan) {
        require(plan.stops.size() == 3 && plan.legs.size() == 2 && plan.tips.size() == 1, "plan shape");
        require(SAMPLE.get(1).id.equals(plan.stops.get(0).placeId), "read response order, not input order");
        require(plan.legs.get(0).mode == OvsaClient.Transport.PUBLIC_TRANSIT, "read transit");
        require("现场确认景点开放时间".equals(plan.tips.get(0)), "decode UTF-8 tips");
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] value, boolean chunked) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, chunked ? 0 : value.length);
        try (var out = exchange.getResponseBody()) { out.write(value); }
    }

    private static void expectFailure(OvsaClient.Problem problem, int status, Task test) throws Exception {
        try {
            test.run();
            throw new AssertionError("expected " + problem);
        } catch (OvsaClient.Failure failure) {
            require(failure.problem == problem && failure.status == status, "observed " + failure.problem + "/" + failure.status);
        }
    }

    private static void expectArgument(Task test) throws Exception {
        try {
            test.run();
            throw new AssertionError("expected invalid argument");
        } catch (IllegalArgumentException expected) {
            // expected by contract
        }
    }

    private static void require(boolean pass, String why) {
        if (!pass) throw new AssertionError(why);
    }

    private interface Task { void run() throws Exception; }
}
