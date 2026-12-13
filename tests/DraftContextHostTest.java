package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Regression check for issue #758: swapping a draft stop for a
 * different place that happens to share its name （入口 west -> 入口
 * east, different id and coordinates) left the conversation showing
 * only 「从地图带入」, because divergence was decided by comparing the
 * two display titles. Identity -- place id, coordinates and order --
 * decides; a same-name changed stop keeps its coordinates in the
 * 「当前草案」 title so the two 入口 stay distinguishable.
 */
final class DraftContextHostTest {
    private static int assertions;

    private static DraftContext.Stop stop(String id, String name,
            double lon, double lat) {
        return new DraftContext.Stop(id, name, lon, lat);
    }

    private static void check(String actual, String expected, String label) {
        assertions++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected <" + expected
                + "> but was <" + actual + ">");
    }

    public static void main(String[] args) {
        var west = stop("west", "入口", 120.10000, 30.20000);
        var east = stop("east", "入口", 120.30000, 30.40000);
        var lake = stop("lake", "西湖", 120.14000, 30.24000);
        var hill = stop("hill", "宝石山", 120.15000, 30.26000);
        var original = List.of(west, lake, hill);

        check(DraftContext.plannedTitle(original, original), null,
            "unchanged draft shows no current-draft line");
        check(DraftContext.plannedTitle(original,
                List.of(east, lake, hill)),
            "入口（30.40000, 120.30000）  ·  西湖  ·  宝石山",
            "same-name swap is a changed draft, coordinates kept (#758)");
        check(DraftContext.plannedTitle(original,
                List.of(stop("east-gate", "东入口", 120.30000, 30.40000),
                    lake, hill)),
            "东入口  ·  西湖  ·  宝石山",
            "differently named swap needs no coordinates");
        check(DraftContext.plannedTitle(original,
                List.of(lake, west, hill)),
            "西湖  ·  入口  ·  宝石山",
            "reorder alone is a changed draft");
        check(DraftContext.plannedTitle(List.of(west, east, hill),
                List.of(east, west, hill)),
            "入口（30.40000, 120.30000）  ·  入口（30.20000, 120.10000）"
                + "  ·  宝石山",
            "reordering two same-name stops labels both");
        check(DraftContext.plannedTitle(original,
                List.of(stop("west", "入口", 120.11000, 30.20000),
                    lake, hill)),
            "入口（30.20000, 120.11000）  ·  西湖  ·  宝石山",
            "same id at moved coordinates is a changed draft");
        check(DraftContext.plannedTitle(original,
                List.of(stop("west", "西入口", 120.10000, 30.20000),
                    lake, hill)),
            null,
            "display name alone does not mark divergence");
        check(DraftContext.plannedTitle(original, null), null,
            "no draft yet");
        check(DraftContext.plannedTitle(null, original),
            "入口  ·  西湖  ·  宝石山",
            "no recorded original still shows the draft");
        // Restored state without the selected route: original ids
        // with unknown (NaN) coordinates still decide by id/order.
        var idOnly = List.of(
            stop("west", "入口", Double.NaN, Double.NaN),
            stop("lake", "西湖", Double.NaN, Double.NaN),
            stop("hill", "宝石山", Double.NaN, Double.NaN));
        check(DraftContext.plannedTitle(idOnly, original), null,
            "id-only original matches the same stops");
        check(DraftContext.plannedTitle(idOnly, List.of(east, lake, hill)),
            "入口（30.40000, 120.30000）  ·  西湖  ·  宝石山",
            "id-only original still catches the same-name swap (#758)");
        System.out.println("DraftContextHostTest: " + assertions
            + " cases passed");
    }
}
