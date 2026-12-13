package com.example.travelguide.places;

/**
 * Regression for issue #198: after the user tapped 我的位置 and the map
 * centred on them, a late road result for the same edited draft was
 * republished and drawTrip always re-framed the whole trip, pulling
 * the camera away from the user's position. The same-draft redraw may
 * update polylines but must not move a camera the user positioned;
 * a genuinely new trip still frames its route.
 *
 * Regression for issue #244: finger drag/pinch/double-tap on the map
 * itself never reached this state, so a late same-draft road result
 * re-framed the trip over the area the user had dragged to. Map touch
 * actions that move the camera (drag, second finger for pinch) and a
 * double-tap zoom must claim the camera like 我的位置 does; a plain
 * tap (down/up, long-press pin drop) must not.
 */
public final class TripCameraStateHostTest {
    private static int cases;

    public static void main(String[] args) {
        Object draft = new Object();
        Object edited = new Object();

        // First show of a trip frames the route; a same-draft road
        // result arriving before any user camera move may frame again
        // (e.g. the first draw was deferred for size).
        TripCameraState camera = new TripCameraState(null, false, false);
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
        TripCameraState other = new TripCameraState(null, false, false);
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
        TripCameraState early = new TripCameraState(null, false, false);
        early.userMovedCamera();
        early.tripShown(draft);
        equal(true, early.frameTripOnDraw());
        cases++;

        // Rotation: the restored state keeps the user's camera for the
        // retained trip, until a different trip is shown.
        TripCameraState rotated = new TripCameraState(draft, true, false);
        rotated.tripShown(draft);
        equal(false, rotated.frameTripOnDraw());
        rotated.tripShown(edited);
        equal(true, rotated.frameTripOnDraw());
        cases++;

        // Issue #244: dragging the map claims the camera for the
        // current draft; the late same-draft road result keeps it.
        // MotionEvent action values: DOWN=0, UP=1, MOVE=2, CANCEL=3,
        // POINTER_DOWN=5.
        TripCameraState dragged = new TripCameraState(null, false, false);
        dragged.tripShown(draft);
        equal(true, dragged.frameTripOnDraw());
        equal(false, dragged.touchAction(0));
        equal(true, dragged.frameTripOnDraw());
        equal(true, dragged.touchAction(2));
        dragged.tripShown(draft);
        equal(false, dragged.frameTripOnDraw());
        cases++;

        // Pinch starts with a second finger down: that claims too,
        // even before any MOVE arrives.
        TripCameraState pinched = new TripCameraState(null, false, false);
        pinched.tripShown(draft);
        equal(true, pinched.touchAction(5));
        pinched.tripShown(draft);
        equal(false, pinched.frameTripOnDraw());
        cases++;

        // Double-tap zooms the map, so it claims the camera as well.
        TripCameraState doubleTapped = new TripCameraState(null, false, false);
        doubleTapped.tripShown(draft);
        doubleTapped.doubleTapZoom();
        doubleTapped.tripShown(draft);
        equal(false, doubleTapped.frameTripOnDraw());
        cases++;

        // A plain tap / long-press (down then up, no move) does not
        // move the camera and must not block framing the trip.
        TripCameraState tapped = new TripCameraState(null, false, false);
        tapped.tripShown(draft);
        equal(false, tapped.touchAction(0));
        equal(false, tapped.touchAction(1));
        equal(false, tapped.touchAction(3));
        tapped.tripShown(draft);
        equal(true, tapped.frameTripOnDraw());
        cases++;

        // A gesture on the old trip does not block framing a new one.
        dragged.tripShown(edited);
        equal(true, dragged.frameTripOnDraw());
        cases++;

        // Issue #699: a fix requested before the user re-framed
        // the map must not move the camera when it lands late.
        // A new request allows a camera move again; any
        // later user claim (drag, pinch, double-tap, pin focus)
        // supersedes the pending camera move, while no claim
        // leaves the move in place.
        TripCameraState locating = new TripCameraState(null, false, false);
        locating.tripShown(draft);
        locating.locateRequested();
        equal(false, locating.movedSinceLocate());
        locating.touchAction(2);
        equal(true, locating.movedSinceLocate());
        cases++;

        // A claim made before the request does not block it:
        // tapping the crosshair again re-requests the move.
        locating.locateRequested();
        equal(false, locating.movedSinceLocate());
        locating.doubleTapZoom();
        equal(true, locating.movedSinceLocate());
        cases++;

        // Plain taps do not claim, so they do not cancel a
        // pending locate move either.
        TripCameraState tappedWhileLocating =
            new TripCameraState(null, false, false);
        tappedWhileLocating.locateRequested();
        tappedWhileLocating.touchAction(0);
        tappedWhileLocating.touchAction(1);
        equal(false, tappedWhileLocating.movedSinceLocate());
        cases++;

        // #785: these histories both leave userMoved=true and a
        // pending fix. Only the gesture after the tap cancels following.
        for (boolean dragAfter : new boolean[]{true, false}) {
            TripCameraState waiting = new TripCameraState(draft, false, false);
            if (!dragAfter) waiting.touchAction(2);
            waiting.locateRequested();
            if (dragAfter) waiting.touchAction(2);
            for (int turn = 0; turn < 2; turn++) {
                waiting = new TripCameraState(draft, waiting.userMoved(),
                    waiting.movedSinceLocate());
                equal(true, waiting.userMoved());
                equal(dragAfter, waiting.movedSinceLocate());
                equal(false, waiting.frameTripOnDraw());
            }
            waiting.touchAction(5); // pinch on the recreated map
            equal(true, waiting.movedSinceLocate());
            waiting.locateRequested();
            equal(false, waiting.movedSinceLocate());
            cases++;
        }

        // A new trip may frame itself without reviving an old locate.
        TripCameraState changed = new TripCameraState(draft, true, true);
        changed.tripShown(edited);
        equal(true, changed.frameTripOnDraw());
        equal(true, changed.movedSinceLocate());
        cases++;

        // Issue #837: a camera lock saved for route A must not be
        // re-applied to route X swapped in while the panel was gone;
        // the same route (road completion, rename) keeps it, and a
        // lock with no recorded route never transfers.
        equal(true, TripCameraState.restoredUserMoved("A@30,120", "A@30,120", true));
        equal(false, TripCameraState.restoredUserMoved("A@30,120", "X@31,121", true));
        equal(false, TripCameraState.restoredUserMoved(null, "A@30,120", true));
        equal(false, TripCameraState.restoredUserMoved("A@30,120", null, true));
        equal(false, TripCameraState.restoredUserMoved("A@30,120", "A@30,120", false));
        cases++;

        System.out.println("TripCameraStateHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
