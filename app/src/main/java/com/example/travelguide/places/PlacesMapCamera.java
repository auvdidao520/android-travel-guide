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

    /**
     * Who owns the camera across draws (#593). A partial first draw
     * auto-frames only the markers that drew; that must not claim
     * the camera, or the successful redraw draws every marker yet
     * leaves the lens on the partial view. Only a complete
     * auto-frame, a manual move, or a restored genuine user view
     * suppresses reframing. Auto-framing alone is never saved as a
     * user view: after recreation the same set reframes identically
     * and a partial recreation can still recover.
     */
    static final class Framing {
        private boolean userOwned;
        private boolean framedAll;

        /** @param restoredUserView saved flag: the restored camera
         *     is the user's own view, not an auto-frame (#174) */
        Framing(boolean restoredUserView) {
            userOwned = restoredUserView;
        }

        InitialMove moveFor(boolean hasDifferentPoint) {
            return initialMove(userOwned || framedAll, hasDifferentPoint);
        }

        /** Record one draw's framing outcome. */
        void framed(int drawn, int total, boolean cameraFailed) {
            framedAll = drawn > 0 && drawn >= total && !cameraFailed;
        }

        // MotionEvent masked-action values, mirrored pure-Java like
        // TripCameraState (#244): drag (MOVE) and a second finger
        // landing for pinch/rotate (POINTER_DOWN) claim the camera;
        // a plain tap does not.
        private static final int ACTION_MOVE = 2;
        private static final int ACTION_POINTER_DOWN = 5;

        /** @return whether this touch claimed the camera */
        boolean touchAction(int maskedAction) {
            if (maskedAction != ACTION_MOVE && maskedAction != ACTION_POINTER_DOWN)
                return false;
            userOwned = true;
            return true;
        }

        /** Double-tap zooms: the user owns the camera now. */
        void doubleTapZoom() {
            userOwned = true;
        }

        /** Saved across recreation; only a genuine user view. */
        boolean userOwned() {
            return userOwned;
        }
    }

    /**
     * Finite wait for the SDK's map-loaded callback (#348), matching
     * the home map's load wait: past this the preview says the base
     * map is unavailable and offers an in-place retry instead of
     * spinning on the loading text forever.
     */
    static final long LOAD_WAIT_MS = 12_000L;

    /**
     * Whether a map-loaded callback belongs to the load now in
     * progress. Every (re)load bumps the generation, so a late
     * callback from a superseded MapView cannot draw markers or
     * rewrite the status over the reload (#348).
     */
    static boolean isCurrentLoad(int callbackGeneration, int currentGeneration) {
        return callbackGeneration > 0 && callbackGeneration == currentGeneration;
    }

    /**
     * Header line after the markers are drawn (#347). The AMap SDK's
     * addMarker swallows its own failures and returns null, so the
     * count handed in is not the count on the map: report what was
     * actually drawn and name any shortfall instead of claiming
     * every place is shown.
     */
    /** Draws one marker; false when the SDK reports it did not draw. */
    interface MarkerDrawer {
        boolean draw(int index);
    }

    /**
     * Draw every marker, guarding each one (#565). The base map has
     * already loaded when this runs, so one marker's icon drawing
     * throwing must not escape the loaded callback: that callback
     * had already cancelled the load timeout and retry, leaving the
     * status on "loading" forever with the drawn markers unclaimed.
     * A throwing or null-result marker is a shortfall the status
     * names (#347); markers before and after it still draw.
     *
     * @return how many markers actually drew
     */
    static int drawMarkers(int total, MarkerDrawer drawer) {
        int drawn = 0;
        for (int i = 0; i < total; i++) {
            try {
                if (drawer.draw(i)) drawn++;
            } catch (RuntimeException | LinkageError markerFailed) {
                // Shortfall, reported by markerStatus; keep drawing.
            }
        }
        return drawn;
    }

    static String markerStatus(int drawn, int total) {
        if (drawn >= total) return "高德地图标记 · " + total + " 个点";
        return "高德地图标记 · 已显示 " + drawn + "/" + total
                + " 个点，" + (total - drawn) + " 个未能画出";
    }
}
