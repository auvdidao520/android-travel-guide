package com.example.travelguide.itinerary;

/**
 * Regression for issue #163: a save still in flight across rotation left
 * the recreated page able to edit. Replacing the last stop with a
 * same-named place (different id and coordinates) and saving again
 * reused the first save's operation id, and the store judged identity
 * by request/snapshot text only — identical here — so it reported
 * 已保存 while history kept the first route's coordinates.
 *
 * One operation id must therefore only ever vouch for the route it
 * actually stored: same text with a different route is a different
 * save, unless the stored route was later edited in history (then the
 * stored row is still this save, just edited since).
 */
public final class ItinerarySaveIdentityHostTest {
    private static int cases;

    public static void main(String[] args) {
        String request = "慢慢逛";
        String snapshot = "西湖\n灵隐寺\n龙井村";
        String routeA = "{\"stops\":[\"west\",\"lingyin\",\"longjing-a\"]}";
        String routeB = "{\"stops\":[\"west\",\"lingyin\",\"longjing-b\"]}";

        // Retry of the very same save (rotation dropped the callback):
        // identical text and route is the same save, no second row.
        equal(true, ItinerarySaveIdentity.matches(request, snapshot, false, routeA,
                request, snapshot, false, routeA, false));
        cases++;

        // Issue #163: same names, same text, different last-stop route.
        // The first save's receipt must not vouch for this content.
        equal(false, ItinerarySaveIdentity.matches(request, snapshot, false, routeB,
                request, snapshot, false, routeA, false));
        cases++;

        // A route edited in history after the save landed is still this
        // save; retrying the original content must not conflict.
        equal(true, ItinerarySaveIdentity.matches(request, snapshot, false, routeA,
                request, snapshot, false, routeB, true));
        cases++;

        // Text differences were already a conflict and stay one.
        equal(false, ItinerarySaveIdentity.matches(request, snapshot + "\n茶", false, routeA,
                request, snapshot, false, routeA, false));
        equal(false, ItinerarySaveIdentity.matches("快点", snapshot, false, routeA,
                request, snapshot, false, routeA, false));
        equal(false, ItinerarySaveIdentity.matches(request, snapshot, true, routeA,
                request, snapshot, false, routeA, false));
        cases++;

        // Plans without a route keep the text-only identity they had.
        equal(true, ItinerarySaveIdentity.matches(request, snapshot, false, null,
                request, snapshot, false, null, false));
        equal(false, ItinerarySaveIdentity.matches(request, snapshot, false, routeA,
                request, snapshot, false, null, false));
        cases++;

        System.out.println("ItinerarySaveIdentityHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
