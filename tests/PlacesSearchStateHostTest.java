package com.example.travelguide.places;

import java.util.Objects;

/**
 * Regression for issue #94: rotating the device recreates PlacesActivity,
 * which used to drop the typed city/keyword and fall back to the intent
 * category, so a finished search turned into an empty-keyword search.
 *
 * <p>Also covers issue #173: the profile "收藏地点" entries must open the
 * saved-marks screen directly, while category entries still open search,
 * and a later rotation must keep whichever screen the user switched to.
 */
public final class PlacesSearchStateHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Fresh entry (no saved state): defaults plus the intent category.
        PlacesSearchState fresh = PlacesSearchState.initial("FOOD", false);
        equal("杭州", fresh.city);
        equal("", fresh.keyword);
        equal("FOOD", fresh.category);
        equal(false, fresh.saved);
        cases++;

        // No/blank intent category falls back to sights.
        equal("SIGHT", PlacesSearchState.initial(null, false).category);
        equal("SIGHT", PlacesSearchState.initial("  ", false).category);
        cases++;

        // Rotation after searching 杭州 / shaxianxiaochi under 美食:
        // every field the user set survives the recreate, overriding the
        // intent category the activity was first opened with.
        PlacesSearchState rotated = PlacesSearchState.restore(
            "杭州", "shaxianxiaochi", "FOOD", false, PlacesSearchState.initial("SIGHT", false));
        equal("杭州", rotated.city);
        equal("shaxianxiaochi", rotated.keyword);
        equal("FOOD", rotated.category);
        equal(false, rotated.saved);
        cases++;

        // A second rotation (landscape back to portrait) keeps the same state.
        PlacesSearchState rotatedBack = PlacesSearchState.restore(
            rotated.city, rotated.keyword, rotated.category, rotated.saved,
            PlacesSearchState.initial("SIGHT", false));
        equal(rotated.city, rotatedBack.city);
        equal(rotated.keyword, rotatedBack.keyword);
        equal(rotated.category, rotatedBack.category);
        cases++;

        // Deliberately cleared fields stay cleared; they are not refilled
        // with defaults just because they are empty.
        PlacesSearchState cleared = PlacesSearchState.restore(
            "", "", "HOTEL", false, PlacesSearchState.initial("SIGHT", false));
        equal("", cleared.city);
        equal("", cleared.keyword);
        equal("HOTEL", cleared.category);
        cases++;

        // Missing values (older bundle / partial save) fall back per field.
        PlacesSearchState partial = PlacesSearchState.restore(
            null, null, null, true, PlacesSearchState.initial("FOOD", false));
        equal("杭州", partial.city);
        equal("", partial.keyword);
        equal("FOOD", partial.category);
        equal(true, partial.saved);
        cases++;

        // Issue #173: a profile "收藏地点" entry asks for the saved-marks
        // screen up front, so the page loads local marks (or their empty
        // state) instead of running a search. Search defaults stay in
        // place for when the user switches to "地点搜索".
        PlacesSearchState savedEntry = PlacesSearchState.initial(null, true);
        equal(true, savedEntry.saved);
        equal("杭州", savedEntry.city);
        equal("", savedEntry.keyword);
        equal("SIGHT", savedEntry.category);
        cases++;

        // Issue #173: rotating after switching from the saved entry to
        // search keeps search; the intent's start-saved flag must not
        // pull the recreated page back to the saved-marks screen.
        equal(false, PlacesSearchState.restore(
            "杭州", "西湖", "SIGHT", false, savedEntry).saved);
        // Rotating while still on the saved-marks screen keeps it.
        equal(true, PlacesSearchState.restore(
            "杭州", "", "SIGHT", true, savedEntry).saved);
        cases++;

        // The saved-marks screen is part of the page state too.
        equal(true, PlacesSearchState.restore(
            "苏州", "园林", "SIGHT", true, PlacesSearchState.initial(null, false)).saved);
        cases++;

        // Rapid rotation: a response for a superseded query, or one that
        // lands after its activity instance was destroyed, must not render
        // over the restored page's newer result.
        PlacesSearchState gate = PlacesSearchState.initial("FOOD", false);
        int first = gate.beginQuery();
        equal(true, gate.accepts(first));
        int second = gate.beginQuery();
        equal(false, gate.accepts(first));
        equal(true, gate.accepts(second));
        gate.invalidate();
        equal(false, gate.accepts(second));
        int afterDestroy = gate.beginQuery();
        equal(false, gate.accepts(afterDestroy));
        cases++;

        System.out.println("PASS_PLACES_SEARCH_STATE (" + cases + " cases)");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
