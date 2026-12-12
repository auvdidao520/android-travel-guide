package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Regression for issue #563: opening the AI place picker rebuilt the
 * whole candidate index once per candidate (ordered() per stop), so
 * 3,000 saved places meant ~9,000,000 checks on the UI thread before
 * the dialog appeared. One pass must produce the plannable ID set:
 * every compliant place kept in candidate order, an identical
 * duplicate still one place, and a same-ID candidate disagreeing on
 * name or coordinates excluded exactly as ordered() excludes it.
 */
public final class ItineraryCandidateIndexHostTest {
    private static int assertions;

    public static void main(String[] args) {
        var a = new ItineraryRoute.Stop("A", "甲", 120.1, 30.1);
        var b = new ItineraryRoute.Stop("B", "乙", 120.2, 30.2);
        var c = new ItineraryRoute.Stop("C", "丙", 120.3, 30.3);
        var bMoved = new ItineraryRoute.Stop("B", "乙", 120.9, 30.2);
        var cRenamed = new ItineraryRoute.Stop("C", "丙二", 120.3, 30.3);

        check(new ArrayList<>(ItineraryRoute.plannableIds(
                Arrays.asList(a, b, a, null, c)))
                .equals(List.of("A", "B", "C")),
            "identical duplicates collapse, order kept, null skipped");
        check(new ArrayList<>(ItineraryRoute.plannableIds(
                List.of(a, b, bMoved, c, cRenamed)))
                .equals(List.of("A")),
            "same-ID disagreement on coordinates or name is excluded");
        check(ItineraryRoute.plannableIds(null).isEmpty(), "no candidates, none plannable");
        check(ItineraryRoute.plannableIds(List.of()).isEmpty(), "empty candidates");

        // The full saved list is offered, not a truncated first page:
        // 3,000 distinct candidates all survive the one-pass index.
        List<ItineraryRoute.Stop> many = new ArrayList<>();
        for (int i = 0; i < 3000; i++)
            many.add(new ItineraryRoute.Stop("P" + i, "地点" + i, 120.0 + i * 0.0001, 30.0));
        var ids = ItineraryRoute.plannableIds(many);
        check(ids.size() == 3000, "all 3000 candidates plannable");
        check(new ArrayList<>(ids).get(2999).equals("P2999"), "last candidate kept in order");

        System.out.println("PASS_CANDIDATE_INDEX " + assertions + " assertions");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
