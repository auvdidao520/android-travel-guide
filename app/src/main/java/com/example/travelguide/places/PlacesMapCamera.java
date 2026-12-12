package com.example.travelguide.places;

/**
 * Decides the first camera move of {@link PlacesMapActivity} once the
 * map has loaded. On a cold start the camera frames the markers; when
 * the activity is recreated (rotation, process death) with the same
 * places, the MapView has already restored the centre/zoom the user
 * left, so moving the camera again would throw that view away (#174).
 * Pure Java so the decision can be host-tested without Android; the
 * activity still redraws every marker either way.
 */
final class PlacesMapCamera {
    /** What the map-loaded callback should do with the camera. */
    enum InitialMove {
        /** Leave the restored camera where it is. */
        KEEP,
        /** Centre on the one distinct point at the preview zoom. */
        SINGLE_POINT,
        /** Frame every distinct point. */
        ALL_POINTS
    }

    private PlacesMapCamera() {
    }

    /**
     * @param keepRestoredCamera true when this instance's camera already
     *     holds a view worth keeping: restored from saved state after
     *     recreation, or positioned by an earlier map-loaded callback
     * @param hasDifferentPoint true when the markers cover more than
     *     one distinct point
     */
    static InitialMove initialMove(boolean keepRestoredCamera, boolean hasDifferentPoint) {
        if (keepRestoredCamera) return InitialMove.KEEP;
        return hasDifferentPoint ? InitialMove.ALL_POINTS : InitialMove.SINGLE_POINT;
    }
}
