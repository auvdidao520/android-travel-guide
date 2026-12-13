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
 * <p>The boolean cannot order a pending locate against gestures:
 * a fix requested with the crosshair and delivered after the user
 * dragged elsewhere still pulled the camera back to the blue dot
 * (issue #699). Every user claim therefore also bumps a sequence
 * number; a locate snapshots it at request time and may move the
 * camera only when no claim landed since. A claim from before the
 * request never blocks it, so tapping the crosshair again still
 * returns to the current position.
 */
final class TripCameraState {
    private Object route;
    private boolean userMoved;
    private int claims;

    /** @param route the retained trip's route after recreation, or null */
    TripCameraState(Object route, boolean userMoved) {
        this.route = route;
        this.userMoved = userMoved;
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
        claims++;
    }

    /** Snapshot of user camera claims, taken when a fix is asked. */
    int claimSequence() {
        return claims;
    }

    /** Whether the user re-framed after {@code snapshot} (#699). */
    boolean claimedSince(int snapshot) {
        return claims != snapshot;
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
}
