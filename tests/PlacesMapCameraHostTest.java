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

        // #565: base map loaded, first marker drew, second marker's
        // icon drawing threw. The exception must not escape the
        // loaded callback (which had already cancelled the timeout
        // and retry, leaving "正在加载" forever): the drawn marker
        // stays, later markers still draw, and the shortfall is
        // reported instead of a loading state.
        java.util.List<Integer> attempted = new java.util.ArrayList<>();
        int drawn = PlacesMapCamera.drawMarkers(3, index -> {
            attempted.add(index);
            if (index == 1) throw new RuntimeException("icon draw failed");
            return true;
        });
        equal(2, drawn);
        equal(java.util.List.of(0, 1, 2), attempted);
        equal("高德地图标记 · 已显示 2/3 个点，1 个未能画出",
            PlacesMapCamera.markerStatus(drawn, 3));
        // A null-marker result (SDK swallowed failure, #347) and a
        // linkage error are shortfalls too, never callback escapes.
        equal(1, PlacesMapCamera.drawMarkers(3, index -> {
            if (index == 0) return false;
            if (index == 1) throw new LinkageError("sdk missing");
            return true;
        }));
        equal(0, PlacesMapCamera.drawMarkers(0, index -> true));

        // #593: first draw only got one of two far-apart markers and
        // framed that single point; the redraw then drew both but
        // the camera stayed on the single-point view because the
        // partial success had already marked the camera positioned.
        // A partial auto-frame must not claim the camera: recovery
        // frames everything drawn this time.
        var framing = new PlacesMapCamera.Framing(false);
        equal(PlacesMapCamera.InitialMove.SINGLE_POINT, framing.moveFor(false));
        framing.framed(1, 2, false);
        equal(PlacesMapCamera.InitialMove.ALL_POINTS, framing.moveFor(true));
        framing.framed(2, 2, false);
        equal(PlacesMapCamera.InitialMove.KEEP, framing.moveFor(true));
        // Auto-framing alone is not a user view worth saving: after
        // recreation the same set reframes identically, and a
        // partial recreation can still recover.
        equal(false, framing.userOwned());

        // A manual move after the partial frame owns the camera:
        // recovery must not yank the view back.
        var manual = new PlacesMapCamera.Framing(false);
        equal(PlacesMapCamera.InitialMove.SINGLE_POINT, manual.moveFor(false));
        manual.framed(1, 2, false);
        equal(false, manual.touchAction(0)); // ACTION_DOWN: plain tap
        equal(PlacesMapCamera.InitialMove.ALL_POINTS, manual.moveFor(true));
        equal(true, manual.touchAction(2)); // ACTION_MOVE: drag
        equal(PlacesMapCamera.InitialMove.KEEP, manual.moveFor(true));
        equal(true, manual.userOwned());
        var pinch = new PlacesMapCamera.Framing(false);
        equal(true, pinch.touchAction(5)); // ACTION_POINTER_DOWN
        equal(PlacesMapCamera.InitialMove.KEEP, pinch.moveFor(true));
        var doubleTap = new PlacesMapCamera.Framing(false);
        doubleTap.doubleTapZoom();
        equal(PlacesMapCamera.InitialMove.KEEP, doubleTap.moveFor(false));

        // A restored genuine user view is kept from the start (#174).
        var restored = new PlacesMapCamera.Framing(true);
        equal(PlacesMapCamera.InitialMove.KEEP, restored.moveFor(true));
        equal(true, restored.userOwned());

        // A failed camera move framed nothing: redraw retries it,
        // and nothing drawn claims nothing either.
        var failed = new PlacesMapCamera.Framing(false);
        failed.framed(2, 2, true);
        equal(PlacesMapCamera.InitialMove.ALL_POINTS, failed.moveFor(true));
        failed.framed(0, 2, false);
        equal(PlacesMapCamera.InitialMove.ALL_POINTS, failed.moveFor(true));

        System.out.println("PlacesMapCameraHostTest PASS " + cases + " cases");
    }

    private static void equal(Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
