package com.example.travelguide.places;

/**
 * Regression for issue #174: rotating the places map preview rebuilt
 * {@link PlacesMapActivity} and its map-loaded callback always ran the
 * cold-start camera move again — back to the single marker at zoom 15,
 * or re-framing every marker — overwriting the centre/zoom the user had
 * just adjusted, even though the MapView had restored it from saved
 * state. The initial-move decision now keeps a restored camera and only
 * positions the camera on a cold start; markers are redrawn either way
 * by the activity. This tests the decision only, not the AMap SDK or a
 * real device rotation.
 */
public final class PlacesMapCameraHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Restored after rotation/process recreation (same places):
        // never move the camera, one distinct point or several (#174).
        // KEEP is the branch where the activity calls no moveCamera.
        equal(PlacesMapCamera.InitialMove.KEEP,
            PlacesMapCamera.initialMove(true, false));
        equal(PlacesMapCamera.InitialMove.KEEP,
            PlacesMapCamera.initialMove(true, true));

        // Cold start still positions the camera on the markers: a
        // single distinct point centres at the preview zoom, several
        // distinct points are framed together.
        equal(PlacesMapCamera.InitialMove.SINGLE_POINT,
            PlacesMapCamera.initialMove(false, false));
        equal(PlacesMapCamera.InitialMove.ALL_POINTS,
            PlacesMapCamera.initialMove(false, true));

        // #348: the places preview had no load timeout: if the SDK
        // never fired onMapLoaded the page spun on the loading text
        // with no in-place retry. Each (re)load is a generation; a
        // late callback from a superseded generation must not draw
        // over the reload in progress, and the wait is finite.
        equal(true, PlacesMapCamera.LOAD_WAIT_MS > 0
            && PlacesMapCamera.LOAD_WAIT_MS <= 30_000L);
        equal(true, PlacesMapCamera.isCurrentLoad(3, 3));
        equal(false, PlacesMapCamera.isCurrentLoad(2, 3));
        equal(false, PlacesMapCamera.isCurrentLoad(0, 0));

        // #347: AMap.addMarker can return null (SDK swallows its own
        // failure), so the header must report markers actually drawn,
        // not places handed in. All drawn keeps the plain count; any
        // missing marker is named instead of claiming all are shown.
        equal("高德地图标记 · 2 个点", PlacesMapCamera.markerStatus(2, 2));
        equal("高德地图标记 · 已显示 1/2 个点，1 个未能画出",
            PlacesMapCamera.markerStatus(1, 2));
        equal("高德地图标记 · 已显示 0/1 个点，1 个未能画出",
            PlacesMapCamera.markerStatus(0, 1));

        System.out.println("PlacesMapCameraHostTest PASS " + cases + " cases");
    }

    private static void equal(Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
