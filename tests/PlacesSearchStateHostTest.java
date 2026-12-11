package com.example.travelguide.places;

import java.util.Objects;

/**
 * Regression for issue #94: rotating the device recreates PlacesActivity,
 * which used to drop the typed city/keyword and fall back to the intent
 * category, so a finished search turned into an empty-keyword search.
 */
public final class PlacesSearchStateHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Fresh entry (no saved state): defaults plus the intent category.
        PlacesSearchState fresh = PlacesSearchState.initial("FOOD");
        equal("杭州", fresh.city);
        equal("", fresh.keyword);
        equal("FOOD", fresh.category);
        equal(false, fresh.saved);
        cases++;

        // No/blank intent category falls back to sights.
        equal("SIGHT", PlacesSearchState.initial(null).category);
        equal("SIGHT", PlacesSearchState.initial("  ").category);
        cases++;

        // Rotation after searching 杭州 / shaxianxiaochi under 美食:
        // every field the user set survives the recreate, overriding the
        // intent category the activity was first opened with.
        PlacesSearchState rotated = PlacesSearchState.restore(
            "杭州", "shaxianxiaochi", "FOOD", false, PlacesSearchState.initial("SIGHT"));
        equal("杭州", rotated.city);
        equal("shaxianxiaochi", rotated.keyword);
        equal("FOOD", rotated.category);
        equal(false, rotated.saved);
        cases++;

        // A second rotation (landscape back to portrait) keeps the same state.
        PlacesSearchState rotatedBack = PlacesSearchState.restore(
            rotated.city, rotated.keyword, rotated.category, rotated.saved,
            PlacesSearchState.initial("SIGHT"));
        equal(rotated.city, rotatedBack.city);
        equal(rotated.keyword, rotatedBack.keyword);
        equal(rotated.category, rotatedBack.category);
        cases++;

        // Deliberately cleared fields stay cleared; they are not refilled
        // with defaults just because they are empty.
        PlacesSearchState cleared = PlacesSearchState.restore(
            "", "", "HOTEL", false, PlacesSearchState.initial("SIGHT"));
        equal("", cleared.city);
        equal("", cleared.keyword);
        equal("HOTEL", cleared.category);
        cases++;

        // Missing values (older bundle / partial save) fall back per field.
        PlacesSearchState partial = PlacesSearchState.restore(
            null, null, null, true, PlacesSearchState.initial("FOOD"));
        equal("杭州", partial.city);
        equal("", partial.keyword);
        equal("FOOD", partial.category);
        equal(true, partial.saved);
        cases++;

        // The saved-marks screen is part of the page state too.
        equal(true, PlacesSearchState.restore(
            "苏州", "园林", "SIGHT", true, PlacesSearchState.initial(null)).saved);
        cases++;

        // Rapid rotation: a response for a superseded query, or one that
        // lands after its activity instance was destroyed, must not render
        // over the restored page's newer result.
        PlacesSearchState gate = PlacesSearchState.initial("FOOD");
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
