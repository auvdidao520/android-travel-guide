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

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
