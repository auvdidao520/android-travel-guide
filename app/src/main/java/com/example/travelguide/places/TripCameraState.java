package com.example.travelguide.places;

/**
 * Whether redrawing the trip may frame the whole route, or must leave
 * the camera where the user put it. Pure Java so the ordering rules
 * can be host-tested without Android or the map SDK.
 *
 * <p>A trip is identified by its route instance: a late road result
 * for the same edited draft republishes the same route, while a new
 * trip or a fresh edit arrives as a new route. Once the user has
 * positioned the camera for the current route (我的位置, or focusing a
 * saved pin), a same-route redraw updates markers and polylines only
 * and never pulls the camera back to the trip (issue #198). Showing a
 * different route resets that protection so the new trip still frames
 * its route. The flag is saved with the map state, so rotation keeps
 * the user's camera for the retained trip too.
 */
final class TripCameraState {
    private Object route;
    private boolean userMoved;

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
