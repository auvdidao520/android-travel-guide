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
 *
 * Regression for issue #166: rotation must restore the input boxes as a
 * draft only. Text edited after the last submitted search is not a
 * submission: recreation re-queries the committed city/keyword/category
 * (without recording history), never the unconfirmed draft.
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
        // The automatic first search is the committed query, so editing
        // the boxes before any manual search cannot become the query a
        // rotation re-runs.
        equal("杭州", fresh.committedCity);
        equal("", fresh.committedKeyword);
        equal("FOOD", fresh.committedCategory);
        cases++;

        // No/blank intent category falls back to sights.
        equal("SIGHT", PlacesSearchState.initial(null, false).category);
        equal("SIGHT", PlacesSearchState.initial("  ", false).category);
        cases++;

        // Rotation after searching 杭州 / shaxianxiaochi under 美食:
        // every field the user set survives the recreate, overriding the
        // intent category the activity was first opened with.
        PlacesSearchState rotated = PlacesSearchState.restore(
            "杭州", "shaxianxiaochi", "FOOD",
            "杭州", "shaxianxiaochi", "FOOD", false, PlacesSearchState.initial("SIGHT"));
        equal("杭州", rotated.city);
        equal("shaxianxiaochi", rotated.keyword);
        equal("FOOD", rotated.category);
        equal(false, rotated.saved);
        equal("杭州", rotated.committedCity);
        equal("shaxianxiaochi", rotated.committedKeyword);
        equal("FOOD", rotated.committedCategory);
        cases++;

        // A second rotation (landscape back to portrait) keeps the same state.
        PlacesSearchState rotatedBack = PlacesSearchState.restore(
            rotated.city, rotated.keyword, rotated.category,
            rotated.committedCity, rotated.committedKeyword, rotated.committedCategory,
            rotated.saved, PlacesSearchState.initial("SIGHT"));
        equal(rotated.city, rotatedBack.city);
        equal(rotated.keyword, rotatedBack.keyword);
        equal(rotated.category, rotatedBack.category);
        equal(rotated.committedCity, rotatedBack.committedCity);
        equal(rotated.committedKeyword, rotatedBack.committedKeyword);
        equal(rotated.committedCategory, rotatedBack.committedCategory);
        cases++;

        // Deliberately cleared fields stay cleared; they are not refilled
        // with defaults just because they are empty.
        PlacesSearchState cleared = PlacesSearchState.restore(
            "", "", "HOTEL", "杭州", "西湖", "SIGHT", false,
            PlacesSearchState.initial("SIGHT"));
        equal("", cleared.city);
        equal("", cleared.keyword);
        equal("HOTEL", cleared.category);
        // Clearing the boxes without searching does not clear the query
        // whose results are on screen.
        equal("杭州", cleared.committedCity);
        equal("西湖", cleared.committedKeyword);
        equal("SIGHT", cleared.committedCategory);
        cases++;

        // Missing values (older bundle / partial save) fall back per field.
        PlacesSearchState partial = PlacesSearchState.restore(
            null, null, null, null, null, null, true, PlacesSearchState.initial("FOOD"));
        equal("杭州", partial.city);
        equal("", partial.keyword);
        equal("FOOD", partial.category);
        equal(true, partial.saved);
        equal("杭州", partial.committedCity);
        equal("", partial.committedKeyword);
        equal("FOOD", partial.committedCategory);
        cases++;

        // Legacy bundle (saved before committed fields existed) with an
        // edited draft: the draft stays a draft; the fallback committed
        // query is what recreation may re-run.
        PlacesSearchState legacy = PlacesSearchState.restore(
            "绍兴", "兰亭", "SIGHT", null, null, null, false,
            PlacesSearchState.initial("SIGHT"));
        equal("绍兴", legacy.city);
        equal("兰亭", legacy.keyword);
        equal("杭州", legacy.committedCity);
        equal("", legacy.committedKeyword);
        equal("SIGHT", legacy.committedCategory);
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
            "杭州", "西湖", "SIGHT", "杭州", "西湖", "SIGHT", false, savedEntry).saved);
        // Rotating while still on the saved-marks screen keeps it.
        equal(true, PlacesSearchState.restore(
            "杭州", "", "SIGHT", "杭州", "", "SIGHT", true, savedEntry).saved);
        cases++;

        // The saved-marks screen is part of the page state too.
        equal(true, PlacesSearchState.restore(
            "苏州", "园林", "SIGHT", "苏州", "园林", "SIGHT", true,
            PlacesSearchState.initial(null, false)).saved);
        PlacesSearchState savedScreen = PlacesSearchState.restore(
            "绍兴", "兰亭", "SIGHT", "苏州", "园林", "SIGHT", true,
            PlacesSearchState.initial(null));
        equal(true, savedScreen.saved);
        equal("绍兴", savedScreen.city);
        equal("兰亭", savedScreen.keyword);
        equal("苏州", savedScreen.committedCity);
        equal("园林", savedScreen.committedKeyword);
        cases++;

        // Issue #166: searched 杭州/西湖, then edited the boxes to
        // 绍兴/兰亭 without pressing search, then rotated. The boxes
        // come back with the draft, but the committed query recreation
        // re-runs is still 杭州/西湖.
        PlacesSearchState edited = PlacesSearchState.restore(
            "绍兴", "兰亭", "SIGHT", "杭州", "西湖", "SIGHT", false,
            PlacesSearchState.initial("SIGHT"));
        equal("绍兴", edited.city);
        equal("兰亭", edited.keyword);
        equal("杭州", edited.committedCity);
        equal("西湖", edited.committedKeyword);
        equal("SIGHT", edited.committedCategory);
        cases++;

        // Pressing search is what commits: commit() moves the committed
        // query to the confirmed text, and only then may a rotation
        // re-run it.
        PlacesSearchState confirming = PlacesSearchState.restore(
            "绍兴", "兰亭", "FOOD", "杭州", "西湖", "SIGHT", false,
            PlacesSearchState.initial("SIGHT"));
        confirming.commit("绍兴", "兰亭", "FOOD");
        equal("绍兴", confirming.committedCity);
        equal("兰亭", confirming.committedKeyword);
        equal("FOOD", confirming.committedCategory);
        // Draft fields are untouched by committing.
        equal("绍兴", confirming.city);
        equal("兰亭", confirming.keyword);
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

        // Issue #246: planner entry follows the loading state.
        PlacesSearchState loading = PlacesSearchState.initial("SIGHT", false);
        equal(true, loading.plannerEntryEnabled());
        int pending = loading.beginQuery();
        equal(false, loading.plannerEntryEnabled());
        // A superseded query settling does not settle the current one.
        int current = loading.beginQuery();
        loading.finishQuery(pending, true);
        equal(false, loading.plannerEntryEnabled());
        // Settling the current query (even with zero results, which is
        // the only case that may say 没有可选地点) re-enables the entry.
        loading.finishQuery(current, true);
        equal(true, loading.plannerEntryEnabled());
        cases++;

        // A terminal state reached without a query response (no key,
        // no consent, empty city) settles the entry too, so it cannot
        // stay disabled forever.
        PlacesSearchState terminal = PlacesSearchState.initial("SIGHT", false);
        int blocked = terminal.beginQuery();
        equal(false, terminal.plannerEntryEnabled());
        terminal.finishQuery(blocked, true);
        equal(true, terminal.plannerEntryEnabled());
        cases++;

        // Issue #487: a search that explicitly failed is not a
        // successful empty result. The planner entry stays disabled
        // after the failure settles, so it cannot open the picker on
        // the cleared list and claim there are no places to pick.
        PlacesSearchState failed = PlacesSearchState.initial("SIGHT", false);
        int failedQuery = failed.beginQuery();
        equal(false, failed.plannerEntryEnabled());
        failed.finishQuery(failedQuery, false);
        equal(true, failed.queryFailed());
        equal(false, failed.plannerEntryEnabled());
        cases++;

        // Retrying clears the failure while loading, and a successful
        // settle (even with zero results, the only case that may say
        // 没有可选地点) re-enables the entry.
        int retry = failed.beginQuery();
        equal(false, failed.queryFailed());
        equal(false, failed.plannerEntryEnabled());
        failed.finishQuery(retry, true);
        equal(false, failed.queryFailed());
        equal(true, failed.plannerEntryEnabled());
        cases++;

        // A superseded query failing late must not disable the entry
        // for the current query, nor mark it failed.
        PlacesSearchState superseded = PlacesSearchState.initial("SIGHT", false);
        int stale = superseded.beginQuery();
        int live = superseded.beginQuery();
        superseded.finishQuery(stale, false);
        equal(false, superseded.queryFailed());
        equal(false, superseded.plannerEntryEnabled()); // live still loading
        superseded.finishQuery(live, true);
        equal(true, superseded.plannerEntryEnabled());
        cases++;

        // A fresh page has not failed: the entry starts enabled, as
        // before, until a query actually settles as a failure.
        equal(false, PlacesSearchState.initial("SIGHT", false).queryFailed());
        cases++;

        System.out.println("PASS_PLACES_SEARCH_STATE (" + cases + " cases)");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
