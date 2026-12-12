package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Regression for issue #129: a search result without coordinates used to be
 * offered as an ordinary pickable row in the 3-place picker. Picking it (plus
 * two real places) enabled the button and entered the chat, but submitting
 * then failed because no route could be built from it. The picker must only
 * offer places that carry usable coordinates, while still letting the user
 * fill all 3 slots from the valid places in a mixed list, and must be able
 * to say why when fewer than 3 valid places remain.
 */
public final class PlannablePlacesHostTest {
    private static int assertions;

    public static void main(String[] args) {
        // Mixed list from the issue: 3 places with coordinates, 1 without,
        // sitting between them. The coordinate-less row is not offered, the
        // 3 valid places still fill the picker, names/IDs stay aligned.
        var mixed = PlannablePlaces.filter(
            List.of("甲地", "无坐标地", "乙地", "丙地"),
            List.of("A", "X", "B", "C"),
            List.of("甲路1号", "无坐标路", "乙路2号", "丙路3号"),
            Set.of("A", "B", "C"));
        equal(List.of("甲地", "乙地", "丙地"), mixed.names());
        equal(List.of("A", "B", "C"), mixed.ids());
        // Addresses drop in step with their row, staying aligned (#128).
        equal(List.of("甲路1号", "乙路2号", "丙路3号"), mixed.addresses());
        equal(1, mixed.excludedNoCoordinate());
        var offered = PlaceSelection.options(mixed.names(), mixed.ids(), mixed.addresses());
        equal(3, offered.names().size());
        equal(List.of("A", "B", "C"), offered.ids());

        // Valid places short of 3: the counts the picker reports must name
        // the coordinate-less rows as the reason, not a bare shortage.
        var shortOfValid = PlannablePlaces.filter(
            List.of("甲地", "无坐标地一", "乙地", "无坐标地二"),
            List.of("A", "X", "B", "Y"),
            Set.of("A", "B"));
        equal(List.of("甲地", "乙地"), shortOfValid.names());
        equal(2, shortOfValid.excludedNoCoordinate());

        // Filtering happens before PlaceSelection.options, which has no
        // candidate cap (#127): every valid place past the old 30-row cap
        // is still offered, and the coordinate-less row is simply absent.
        ArrayList<String> manyNames = new ArrayList<>(List.of("无坐标地"));
        ArrayList<String> manyIds = new ArrayList<>(List.of("X"));
        java.util.HashSet<String> validIds = new java.util.HashSet<>();
        for (int i = 1; i <= 35; i++) {
            manyNames.add("地点" + i);
            manyIds.add("P" + i);
            validIds.add("P" + i);
        }
        var capped = PlannablePlaces.filter(manyNames, manyIds, validIds);
        equal(35, capped.names().size());
        equal(1, capped.excludedNoCoordinate());
        var cappedOffered = PlaceSelection.options(capped.names(), capped.ids());
        equal(35, cappedOffered.names().size());
        equal("P35", cappedOffered.ids().get(34));

        // The same coordinate-less place listed twice is one excluded place,
        // not two; duplicate valid rows still dedupe in the picker (#87).
        var duplicates = PlannablePlaces.filter(
            List.of("无坐标地", "无坐标地", "甲地", "甲地", "乙地", "丙地"),
            List.of("X", "X", "A", "A", "B", "C"),
            Set.of("A", "B", "C"));
        equal(1, duplicates.excludedNoCoordinate());
        equal(3, PlaceSelection.options(duplicates.names(), duplicates.ids())
            .names().size());

        // No aligned IDs (or no coordinate candidates at all) means nothing
        // can be verified as plannable: offer nothing, count the rows.
        var noIds = PlannablePlaces.filter(
            List.of("甲地", "乙地", "丙地"), null, Set.of("A", "B", "C"));
        equal(List.of(), noIds.names());
        equal(3, noIds.excludedNoCoordinate());
        var noCandidates = PlannablePlaces.filter(
            List.of("甲地", "乙地", "丙地"), List.of("A", "B", "C"), null);
        equal(List.of(), noCandidates.names());
        equal(3, noCandidates.excludedNoCoordinate());

        // Blank rows are not places at all: neither offered nor counted as
        // coordinate-less exclusions.
        var blanks = PlannablePlaces.filter(
            List.of("", "  ", "甲地", "乙地", "丙地"),
            List.of("X", "Y", "A", "B", "C"),
            Set.of("A", "B", "C"));
        equal(List.of("甲地", "乙地", "丙地"), blanks.names());
        equal(0, blanks.excludedNoCoordinate());

        // Issue #250: re-picking exactly the same three places (same IDs,
        // names, order and coordinate route) must reuse the existing
        // conversation instead of clearing its draft and unsent input.
        // Any real change -- order, a replaced stop, moved coordinates --
        // is a new selection.
        var currentNames = List.of("西湖", "灵隐寺", "龙井村");
        var currentIds = List.of("A", "B", "C");
        String route = "[{\"id\":\"A\"},{\"id\":\"B\"},{\"id\":\"C\"}]";
        equal(true, PlaceSelection.sameSelection(currentNames, currentIds, route,
            PlaceSelection.normalize(currentNames, currentIds, 3), route));
        equal(false, PlaceSelection.sameSelection(currentNames, currentIds, route,
            PlaceSelection.normalize(List.of("灵隐寺", "西湖", "龙井村"),
                List.of("B", "A", "C"), 3), route));
        equal(false, PlaceSelection.sameSelection(currentNames, currentIds, route,
            PlaceSelection.normalize(List.of("西湖", "灵隐寺", "九溪"),
                List.of("A", "B", "D"), 3), route));
        equal(false, PlaceSelection.sameSelection(currentNames, currentIds, route,
            PlaceSelection.normalize(currentNames, currentIds, 3),
            "[{\"id\":\"A\",\"latitude\":1},{\"id\":\"B\"},{\"id\":\"C\"}]"));
        equal(false, PlaceSelection.sameSelection(currentNames, currentIds, route,
            PlaceSelection.normalize(currentNames, null, 3), route));
        equal(false, PlaceSelection.sameSelection(List.of(), null, null,
            PlaceSelection.normalize(currentNames, currentIds, 3), route));

        // Issue #241: two places checked in the picker, then rotation.
        // The unsubmitted selection is restored by place ID when the
        // picker reopens over the same candidates, so checking the third
        // place completes the 3 instead of starting over. IDs no longer
        // offered are dropped, duplicates collapse, and the cap of 3
        // still holds for a restored selection.
        equal(List.of(0, 1),
            PlaceSelection.restoredChosen(List.of("A", "B", "C"), List.of("A", "B")));
        equal(List.of(2, 0),
            PlaceSelection.restoredChosen(List.of("A", "B", "C"), List.of("C", "A")));
        equal(List.of(1),
            PlaceSelection.restoredChosen(List.of("A", "B", "C"), List.of("gone", "B", "B")));
        equal(List.of(0, 1, 2),
            PlaceSelection.restoredChosen(List.of("A", "B", "C", "D"),
                List.of("A", "B", "C", "D")));
        equal(List.of(),
            PlaceSelection.restoredChosen(List.of("A", "B", "C"), List.of()));
        equal(List.of(),
            PlaceSelection.restoredChosen(List.of("A", "B", "C"), null));

        // Issue #445: a candidate whose name is only full-width
        // spaces (U+3000) is blank under the planner's Unicode trim;
        // even with a coordinate stop it must not be offered, or the
        // whole trip is rejected at submit.
        var wideBlank = PlannablePlaces.filter(
            List.of("甲地", "\u3000", "乙地", "丙地"),
            List.of("A", "W", "B", "C"),
            Set.of("A", "W", "B", "C"));
        equal(List.of("甲地", "乙地", "丙地"), wideBlank.names());
        equal(List.of("A", "B", "C"), wideBlank.ids());

        System.out.println("PASS_PLANNABLE_PLACES " + assertions + " assertions");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
        assertions++;
    }
}
