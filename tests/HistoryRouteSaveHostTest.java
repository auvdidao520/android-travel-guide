package com.example.travelguide.itinerary;

/**
 * Regression for issue #254: saving a history route edit, then rotating
 * while the write was queued. The recreated page read the old record and
 * restored the pending edit; the original write then landed, but its
 * completion callback was dropped with the destroyed page. Tapping save
 * again CAS-wrote the same route against the stale baseline, updated
 * zero rows, and reported 未能保存 although history already held the new
 * stops. The save decision must recognise "the store already holds
 * exactly the proposed route" as success, without writing again.
 */
public final class HistoryRouteSaveHostTest {
    private static int assertions;

    public static void main(String[] args) {
        String oldRoute = "[{\"id\":\"A\"},{\"id\":\"B\"}]";
        String newRoute = "[{\"id\":\"A\"},{\"id\":\"C\"}]";
        String otherRoute = "[{\"id\":\"A\"},{\"id\":\"D\"}]";

        // The #254 sequence: baseline is the old route, the store already
        // holds the proposed route (the pre-rotation write landed).
        equal(HistoryRouteSave.Decision.ALREADY_SAVED,
            HistoryRouteSave.decide(false, newRoute, oldRoute, newRoute));
        // Ordinary save: store still holds the baseline.
        equal(HistoryRouteSave.Decision.WRITE,
            HistoryRouteSave.decide(false, oldRoute, oldRoute, newRoute));
        // Someone else changed the route meanwhile: a real conflict.
        equal(HistoryRouteSave.Decision.CONFLICT,
            HistoryRouteSave.decide(false, otherRoute, oldRoute, newRoute));
        // A saved day layout freezes the route even if it already matches.
        equal(HistoryRouteSave.Decision.READ_ONLY,
            HistoryRouteSave.decide(true, newRoute, oldRoute, newRoute));
        equal(HistoryRouteSave.Decision.READ_ONLY,
            HistoryRouteSave.decide(true, oldRoute, oldRoute, newRoute));
        // Missing stored route is never claimed as already saved.
        equal(HistoryRouteSave.Decision.CONFLICT,
            HistoryRouteSave.decide(false, null, oldRoute, newRoute));

        System.out.println("PASS_HISTORY_ROUTE_SAVE " + assertions + " assertions");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
        assertions++;
    }
}
