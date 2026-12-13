package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpServer;
import org.json.JSONObject;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Regression check for issue #114: a build that kept the legacy receipt
 * configuration ({@code ovsaMapDraftUrl} + {@code ovsaAsyncMapDraft=true})
 * and then added {@code ovsaPlanTripUrl} silently stayed on the legacy
 * entry — no {@code X-Travel-Route-Evidence: amap-v5-parts} header and no
 * automatic handoff to the travel map, even when both URLs were the same
 * service. The new entry must win whenever it is configured; the legacy
 * entries keep their contract only when it is not.
 *
 * <p>Each case dispatches through the same {@link PlannerEntry#decide}
 * the Activity uses, then through the real client for that entry against
 * loopback servers that record the actual target and road header.
 */
final class PlannerEntryHostTest {
    private static int assertions;

    private record Seen(String method, String path, String roadEvidence, String body) { }

    private static final class Recorder {
        final List<Seen> requests = new CopyOnWriteArrayList<>();
        final HttpServer server;
        final String url;

        Recorder() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/plan-trip", exchange -> {
                String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String road = exchange.getRequestHeaders()
                    .getFirst("X-Travel-Route-Evidence");
                requests.add(new Seen(exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(), road, payload));
                // The new entry submits async and polls /status; the legacy
                // receipt entry is answered with the draft right away. The
                // road header is what tells the two submissions apart when
                // both URLs point at this same server.
                boolean awaiting = "POST".equals(exchange.getRequestMethod())
                    && road != null;
                byte[] body = (awaiting ? "{\"state\":\"awaiting_reply\"}" : draft())
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(awaiting ? 202 : 200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
        }

        List<Seen> posts() {
            return requests.stream().filter(seen -> "POST".equals(seen.method())).toList();
        }

        void reset() {
            requests.clear();
            TripMapPreview.clear();
        }
    }

    public static void main(String[] args) throws Exception {
        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "丙测试点", 120.22, 30.27);
        ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));

        Recorder legacy = new Recorder();
        Recorder current = new Recorder();
        try {
            legacyMapGoals(legacy, selected);

            // 1. Legacy configuration only: original contract, no road
            //    header, no automatic map handoff.
            legacy.reset(); current.reset();
            check(dispatch("", legacy.url, true, selected) == PlannerEntry.ASYNC_MAP_DRAFT,
                "legacy-only build enters the legacy receipt path");
            check(legacy.posts().size() == 1 && legacy.posts().get(0).roadEvidence() == null,
                "legacy-only submit goes to the legacy URL without the road header");
            check(current.requests.isEmpty(), "legacy-only build never touches the new URL");
            check(TripMapPreview.take() == null,
                "legacy-only draft is not auto-delivered to the travel map");

            // 2. New configuration only: road header and map handoff.
            legacy.reset(); current.reset();
            check(dispatch(current.url, "", false, selected) == PlannerEntry.PLAN_TRIP,
                "new-only build enters the automatic-drawing path");
            check(current.posts().size() == 1
                    && "amap-v5-parts".equals(current.posts().get(0).roadEvidence()),
                "new-only submit sends X-Travel-Route-Evidence: amap-v5-parts");
            check(legacy.requests.isEmpty(), "new-only build never touches the legacy URL");
            check(delivered(), "new-only draft is handed to the travel map");

            // 3. Both configured, same URL: the new entry must still win —
            //    this is the silent-ignore case from the issue.
            legacy.reset(); current.reset();
            check(dispatch(legacy.url, legacy.url, true, selected) == PlannerEntry.PLAN_TRIP,
                "both configured with the same URL enters the automatic-drawing path");
            check(legacy.posts().size() == 1
                    && "amap-v5-parts".equals(legacy.posts().get(0).roadEvidence()),
                "same-URL submit carries the road header");
            check(delivered(), "same-URL draft is handed to the travel map");

            // 4. Both configured, different URLs: submit goes to the new
            //    URL with the road header; the legacy URL sees nothing.
            legacy.reset(); current.reset();
            check(dispatch(current.url, legacy.url, true, selected) == PlannerEntry.PLAN_TRIP,
                "both configured with different URLs enters the automatic-drawing path");
            check(current.posts().size() == 1
                    && "amap-v5-parts".equals(current.posts().get(0).roadEvidence()),
                "different-URL submit goes to the new URL with the road header");
            check(legacy.requests.isEmpty(),
                "different-URL build sends nothing to the legacy URL");
            check(delivered(), "different-URL draft is handed to the travel map");

            // Guards: legacy sync draft and the async-off combination keep
            // their existing entries, and a blank new URL counts as unset.
            legacy.reset(); current.reset();
            check(dispatch("", legacy.url, false, selected) == PlannerEntry.MAP_DRAFT,
                "legacy URL without the async switch stays the sync map draft");
            check(legacy.posts().size() == 1 && legacy.posts().get(0).roadEvidence() == null,
                "sync map draft sends no road header");
            check(PlannerEntry.decide(current.url, legacy.url, false) == PlannerEntry.PLAN_TRIP,
                "new URL plus legacy URL with async off enters the new path");
            check(PlannerEntry.decide("  ", legacy.url, true) == PlannerEntry.ASYNC_MAP_DRAFT,
                "blank new URL counts as unconfigured");
            check(PlannerEntry.decide("", "", false) == PlannerEntry.TEXT,
                "no draft endpoint falls back to the text plan entry");

            // Preference length follows the entry that will receive it
            // (#213): the draft entries accept 240 characters, so a
            // 151-character preference must not be cut at the legacy
            // text limit of 120; the text entry keeps its own limit.
            check(PlannerEntry.PLAN_TRIP.preferenceLimit() == 240,
                "automatic drawing accepts a 240-character preference");
            check(PlannerEntry.ASYNC_MAP_DRAFT.preferenceLimit() == 240,
                "legacy receipt draft accepts a 240-character preference");
            check(PlannerEntry.MAP_DRAFT.preferenceLimit() == 240,
                "sync map draft accepts a 240-character preference");
            check(PlannerEntry.TEXT.preferenceLimit() == 120,
                "legacy text entry keeps its 120-character preference limit");

            // Stop count follows the entry too (#728): the new
            // plan-trip contract is 1-3 stops, so one or two chosen
            // places may submit; legacy entries still require three.
            check(PlannerEntry.PLAN_TRIP.minStops() == 1,
                "automatic drawing accepts a single stop");
            check(PlannerEntry.ASYNC_MAP_DRAFT.minStops() == 3,
                "legacy receipt draft still requires three stops");
            check(PlannerEntry.MAP_DRAFT.minStops() == 3,
                "sync map draft still requires three stops");
            check(PlannerEntry.TEXT.minStops() == 3,
                "legacy text entry still requires three stops");
        } finally {
            legacy.server.stop(0);
            current.server.stop(0);
        }
        System.out.println("PASS_PLANNER_ENTRY " + assertions + " assertions");
    }

    // #789: both legacy map paths carry the original goal, not a
    // single-line preference. Check the request at the HTTP boundary.
    private static void legacyMapGoals(Recorder server, ItineraryRoute selected) throws Exception {
        var client = OvsaClient.forMapDraft(server.url, true);
        String goal = "下午出发\r\n\t少走路\n步行";
        for (boolean async : List.of(false, true)) {
            server.reset();
            if (async) new AsyncMapDraft(selected, goal).await(client, () -> true, stage -> { });
            else client.planMapDraft(selected, goal);
            check(server.posts().size() == 1
                    && goal.equals(new JSONObject(server.posts().get(0).body()).getString("goal")),
                "issue 789: preserve line breaks and tabs in one map POST; async=" + async);
        }
        check(!OvsaClient.text("下午出发\n少走路", 120),
            "issue 789: text preferences still require a single line");
        server.reset();
        for (String bad : List.of("甲\f", "\u000B乙", "甲\u001F")) {
            check(!OvsaClient.validCharacters(bad, true),
                "issue 789: reject raw map controls even if trimming would hide them");
        }
        String full = "走".repeat(238) + "\n乙";
        client.planMapDraft(selected, full);
        check(full.equals(new JSONObject(server.posts().get(0).body()).getString("goal")),
            "issue 789: a 240-character map goal is valid unchanged");
        server.reset();
        for (String bad : List.of("下午\u0001出发", "少\u007f走路", "\t\n　", "走".repeat(241))) {
            try {
                client.planMapDraft(selected, bad);
                throw new AssertionError("invalid goal accepted");
            } catch (OvsaClient.Failure invalid) {
                check(invalid.problem == OvsaClient.Problem.INVALID_REQUEST,
                    "issue 789: reject unsupported control, blank or overlong goal locally");
            }
        }
        check(server.requests.isEmpty(), "issue 789: invalid goals send no HTTP request");
    }

    /** Mirrors the Activity dispatch: decide once, then run that entry's real client. */
    private static PlannerEntry dispatch(String planTripUrl, String mapDraftUrl,
            boolean asyncMapDraft, ItineraryRoute selected) throws Exception {
        PlannerEntry entry = PlannerEntry.decide(planTripUrl, mapDraftUrl, asyncMapDraft);
        try {
        switch (entry) {
            case PLAN_TRIP -> TripMapPreview.publish(new AsyncPlanTrip(selected, "慢慢逛")
                .await(new PlanTripClient(planTripUrl, true), () -> true, stage -> { }));
            case ASYNC_MAP_DRAFT -> new AsyncMapDraft(selected, "慢慢逛").await(
                OvsaClient.forMapDraft(mapDraftUrl, true), () -> true, progress -> { });
            case MAP_DRAFT -> OvsaClient.forMapDraft(mapDraftUrl, true)
                .planMapDraft(selected, "慢慢逛");
            case TEXT -> throw new AssertionError("text entry must not dispatch in this test");
        }
        } catch (OvsaClient.Failure failure) {
            throw new AssertionError(entry + " dispatch failed: "
                + failure.problem + " status=" + failure.status, failure);
        }
        return entry;
    }

    private static boolean delivered() {
        TripMapPreview preview = TripMapPreview.take();
        return preview != null && preview.route().stops().stream()
            .map(stop -> stop.id).toList().equals(List.of("B", "A", "C"));
    }

    private static String draft() {
        return """
            {"draft":{"status":"draft","revision":"123e4567-e89b-12d3-a456-426614174000",
             "coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false},
               {"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false},
               {"placeId":"C","name":"丙测试点","longitude":120.22,"latitude":30.27,"lockedVisited":false}],
             "legs":[
               {"fromPlaceId":"B","toPlaceId":"A","mode":"walk","status":"pending"},
               {"fromPlaceId":"A","toPlaceId":"C","mode":"taxi","status":"unavailable"}],
             "notes":["慢慢逛"]}}
            """;
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
