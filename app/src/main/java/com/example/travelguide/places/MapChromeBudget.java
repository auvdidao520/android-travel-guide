package com.example.travelguide.places;

/** Pixel budget for the regular map chrome and its two optional scroll viewports. */
final class MapChromeBudget {
    final boolean hideHeader;
    final int tripHeight;
    final int pinHeight;

    private MapChromeBudget(boolean hideHeader, int tripHeight, int pinHeight) {
        this.hideHeader = hideHeader;
        this.tripHeight = tripHeight;
        this.pinHeight = pinHeight;
    }

    static MapChromeBudget fit(int height, int fixedDock, int headerBottom,
            int gap, int wantedTrip, int wantedPins, int minViewport) {
        int room = Math.max(0, height - fixedDock - gap);
        int belowHeader = Math.max(0, room - headerBottom);
        int readable = Math.min(wantedTrip, minViewport) + Math.min(wantedPins, minViewport);
        boolean hide = headerBottom > 0 && belowHeader < readable;
        int available = hide ? room : belowHeader;

        if (wantedTrip + wantedPins <= available)
            return new MapChromeBudget(hide, wantedTrip, wantedPins);
        if (wantedPins == 0) return new MapChromeBudget(hide, available, 0);
        if (wantedTrip == 0) return new MapChromeBudget(hide, 0, available);

        // Split an oversubscribed viewport, then give any unused share to
        // the other drawer. Fixed controls never compete in this split.
        int trip = Math.min(wantedTrip, available / 2);
        int pins = Math.min(wantedPins, available - trip);
        trip = Math.min(wantedTrip, available - pins);
        return new MapChromeBudget(hide, trip, pins);
    }
}
