package com.example.travelguide.places;

/**
 * Regression for issue #198: after the user tapped 我的位置 and the map
 * centred on them, a late road result for the same edited draft was
 * republished and drawTrip always re-framed the whole trip, pulling
 * the camera away from the user's position. The same-draft redraw may
 * update polylines but must not move a camera the user positioned;
 * a genuinely new trip still frames its route.
 */
public final class TripCameraStateHostTest {
    private static int cases;

    public static void main(String[] args) {
        Object draft = new Object();
        Object edited = new Object();

        // First show of a trip frames the route; a same-draft road
        // result arriving before any user camera move may frame again
        // (e.g. the first draw was deferred for size).
        TripCameraState camera = new TripCameraState(null, false);
        camera.tripShown(draft);
        equal(true, camera.frameTripOnDraw());
        camera.tripShown(draft);
        equal(true, camera.frameTripOnDraw());
        cases++;

        // Locate first, late road second: the redraw keeps the user's
        // camera instead of re-framing the trip (#198).
        camera.userMovedCamera();
        camera.tripShown(draft);
        equal(false, camera.frameTripOnDraw());
        cases++;

        // Road first, locate second: locating is the last word, and a
        // further same-draft result still does not steal the camera.
        TripCameraState other = new TripCameraState(null, false);
        other.tripShown(draft);
        equal(true, other.frameTripOnDraw());
        other.tripShown(draft);
        other.userMovedCamera();
        other.tripShown(draft);
        equal(false, other.frameTripOnDraw());
        cases++;

        // A new trip (new route instance) frames its route again even
        // though the user had positioned the camera for the old one.
        camera.tripShown(edited);
        equal(true, camera.frameTripOnDraw());
        cases++;

        // Locating before any trip is shown does not block framing the
        // first trip that arrives afterwards.
        TripCameraState early = new TripCameraState(null, false);
        early.userMovedCamera();
        early.tripShown(draft);
        equal(true, early.frameTripOnDraw());
        cases++;

        // Rotation: the restored state keeps the user's camera for the
        // retained trip, until a different trip is shown.
        TripCameraState rotated = new TripCameraState(draft, true);
        rotated.tripShown(draft);
        equal(false, rotated.frameTripOnDraw());
        rotated.tripShown(edited);
        equal(true, rotated.frameTripOnDraw());
        cases++;

        System.out.println("TripCameraStateHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
