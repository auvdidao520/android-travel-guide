package com.example.travelguide.itinerary;

import org.json.JSONObject;

import java.util.List;

/**
 * Regression check for issue #100: a validated async (native ticket) draft
 * must keep the server-issued revision, or the conversation cannot offer
 * "在地图上编辑" before the first save. The revision is the exact value the
 * server validated, never a locally invented one.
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

        // Issue #113: a place may legally be named like a suggestion or a
        // tip. Row kind must come from the draft structure (stop / leg /
        // note), never from the place name's prefix, so such stops stay
        // numbered while real transport suggestions and tips do not.
        var south = new ItineraryRoute.Stop("S", "建议从南门进", 120.12, 30.25);
        var meet = new ItineraryRoute.Stop("M", "提示：南门集合", 120.17, 30.26);
        var lake = new ItineraryRoute.Stop("L", "西湖南门", 120.22, 30.27);
        ItineraryRoute picked = ItineraryRoute.ordered(
            List.of(lake, meet, south), List.of("L", "M", "S"));
        var prefixed = PlanTripClient.parse(new JSONObject(prefixedResponse(revision)), picked);
        List<PlanRow> rows = prefixed.rows();
        check(rows.stream().map(PlanRow::kind).toList().equals(List.of(
                PlanRow.Kind.STOP, PlanRow.Kind.TIP, PlanRow.Kind.TRANSPORT,
                PlanRow.Kind.STOP, PlanRow.Kind.TRANSPORT,
                PlanRow.Kind.STOP, PlanRow.Kind.TIP)),
            "prefixed place names are stops; legs and notes keep their own kinds");
        check(rows.stream().filter(PlanRow::numbered).map(PlanRow::text).toList()
                .equals(List.of("建议从南门进", "提示：南门集合", "西湖南门")),
            "both prefixed stops are numbered in map order");
        check(rows.get(2).text().startsWith("建议") && !rows.get(2).numbered()
                && rows.get(1).text().startsWith("提示：") && !rows.get(1).numbered()
                && rows.get(6).text().startsWith("提示：") && !rows.get(6).numbered(),
            "real transport suggestions and tips stay unnumbered");
        // Kinds survive the saved-state round trip, names untouched.
        check(rows.stream().map(row -> PlanRow.decode(row.encode())).toList().equals(rows),
            "row kinds survive encode/decode for recreation");

        // A lone prefixed stop still yields one numbered row.
        ItineraryRoute single = ItineraryRoute.ordered(List.of(meet), List.of("M"));
        var lone = PlanTripClient.parse(new JSONObject(singleResponse(revision)), single);
        check(lone.rows().size() == 1 && lone.rows().get(0).numbered()
                && lone.rows().get(0).text().equals("提示：南门集合"),
            "single prefixed stop is the one numbered row");

        System.out.println("PASS_PLAN_TRIP_CLIENT " + assertions + " assertions");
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

    private static String prefixedResponse(String revision) {
        return """
            {"draft":{"status":"draft","revision":"%s","coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"S","name":"建议从南门进","longitude":120.12,"latitude":30.25,"lockedVisited":false,"note":"带水"},
               {"placeId":"M","name":"提示：南门集合","longitude":120.17,"latitude":30.26,"lockedVisited":false},
               {"placeId":"L","name":"西湖南门","longitude":120.22,"latitude":30.27,"lockedVisited":false}],
             "legs":[
               {"fromPlaceId":"S","toPlaceId":"M","mode":"walk","status":"pending"},
               {"fromPlaceId":"M","toPlaceId":"L","mode":"taxi","status":"unavailable"}],
             "notes":["慢慢逛"]}}
            """.formatted(revision);
    }

    private static String singleResponse(String revision) {
        return """
            {"draft":{"status":"draft","revision":"%s","coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"M","name":"提示：南门集合","longitude":120.17,"latitude":30.26,"lockedVisited":false}],
             "legs":[],
             "notes":[]}}
            """.formatted(revision);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
