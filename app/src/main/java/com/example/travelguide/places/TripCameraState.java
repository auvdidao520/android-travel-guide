package com.example.travelguide.places;

/**
 * Whether redrawing the trip may frame the whole route, or must leave
 * the camera where the user put it. Pure Java so the ordering rules
 * can be host-tested without Android or the map SDK.
 *
 * <p>A trip is identified by its route instance: a late road result
 * for the same edited draft republishes the same route, while a new
 * trip or a fresh edit arrives as a new route. Once the user has
 * positioned the camera for the current route (我的位置, focusing a
 * saved pin, or dragging/pinching/double-tapping the map itself), a
 * same-route redraw updates markers and polylines only
 * and never pulls the camera back to the trip (issue #198). Showing a
 * different route resets that protection so the new trip still frames
 * its route. The flag is saved with the map state, so rotation keeps
 * the user's camera for the retained trip too.
 *
 * <p>Framing a trip and following a pending location fix are
 * independent. With one outstanding fix, the order of the tap
 * and any user gesture fits in one bit: a new request clears it,
 * a subsequent gesture sets it (#699). Preserve that bit across
 * rotation (#785); resuming a fix is not another explicit tap.
 */
final class TripCameraState {
    private Object route;
    private boolean userMoved;
    private boolean movedSinceLocate;

    /** @param route the retained trip's route after recreation, or null */
    TripCameraState(Object route, boolean userMoved, boolean movedSinceLocate) {
        this.route = route;
        this.userMoved = userMoved;
        this.movedSinceLocate = movedSinceLocate;
    }

    /** A trip was handed to the map; a new route may frame itself. */
    void tripShown(Object nextRoute) {
        if (nextRoute != route) {
            route = nextRoute;
            userMoved = false;
        }
    }

    /** The user positioned the camera for the current route. */
    void userMovedCamera() {
        userMoved = true;
        movedSinceLocate = true;
    }

    /** Only an explicit request (not a resume) may reclaim the camera. */
    void locateRequested() {
        movedSinceLocate = false;
    }

    boolean movedSinceLocate() {
        return movedSinceLocate;
    }

    // MotionEvent masked-action values, mirrored so this state stays
    // pure Java: only actions that move the camera claim it. A drag
    // (MOVE) and a second finger landing for pinch/rotate
    // (POINTER_DOWN) claim; a plain tap or long-press pin drop
    // (DOWN/UP/CANCEL, no move) does not (issue #244).
    private static final int ACTION_MOVE = 2;
    private static final int ACTION_POINTER_DOWN = 5;

    /**
     * A touch action on the map surface.
     *
     * @return whether this action claimed the camera for the user
     */
    boolean touchAction(int maskedAction) {
        if (maskedAction != ACTION_MOVE && maskedAction != ACTION_POINTER_DOWN)
            return false;
        userMovedCamera();
        return true;
    }

    /** Double-tap zooms the map: the user owns the camera now. */
    void doubleTapZoom() {
        userMovedCamera();
    }

    /** Whether drawTrip may move the camera to frame the whole route. */
    boolean frameTripOnDraw() {
        return !userMoved;
    }

    /** Saved with the map state so recreation keeps the protection. */
    boolean userMoved() {
        return userMoved;
    }

    /**
     * Whether a saved camera lock may be re-applied after recreation
     * (#837): only to the route it was positioned for, identified by
     * {@code savedRouteKey} vs the retained route's key. A stop
     * swapped while the panel was gone changes the key, so the new
     * route frames itself instead of inheriting the old lock; road
     * completion on the same stops keeps the key and the camera. A lock
     * saved without a route (or for no trip) never transfers.
     */
    static boolean restoredUserMoved(String savedRouteKey,
                                     String currentRouteKey,
                                     boolean savedUserMoved) {
        return savedUserMoved && savedRouteKey != null
            && savedRouteKey.equals(currentRouteKey);
    }
}
