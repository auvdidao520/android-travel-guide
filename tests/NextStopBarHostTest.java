package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Regression for issue #45: the travel map home drew the draft route but
 * offered no next-stop bar, so the next stop and its verifiable leg time
 * were invisible until opening the chat. The bar decision is pure: it
 * summarises the next stop with the queried road duration, and never
 * invents a time that was not verified. Issue #269: a fresh draft has
 * visited nothing, so the next stop is the first stop; the verifiable
 * first leg must not mark it visited.
 */
public final class NextStopBarHostTest {
    private static int cases;

    public static void main(String[] args) {
        // No trip / no stops: no bar at all.
        check("null hidden", false, NextStopBar.of(List.of(), List.of()).visible);
        check("null stops hidden", false, NextStopBar.of(null, null).visible);

        // Fresh three-stop draft: next is the first stop, time unknown,
        // even though the first leg's road time is verified (#269).
        NextStopBar bar = NextStopBar.of(
            List.of("西湖", "雷峰塔", "灵隐寺"),
            List.of(new NextStopBar.Leg(Boolean.TRUE, 1500),
                    new NextStopBar.Leg(Boolean.FALSE, 0)));
        check("visible", true, bar.visible);
        check("next stop", "西湖", bar.nextStop);
        check("next index", 0, bar.nextIndex);
        if (!bar.summary.contains("西湖") || !bar.summary.contains("用时未知"))
            throw new AssertionError("summary: " + bar.summary);
        cases++;
        check("stop count", 3, bar.stopCount);

        // Unverified leg (zero = never queried): time stays unknown.
        NextStopBar unknown = NextStopBar.of(
            List.of("西湖", "雷峰塔"),
            List.of(new NextStopBar.Leg(null, 0)));
        if (!unknown.summary.contains("用时未知"))
            throw new AssertionError("unknown summary: " + unknown.summary);
        cases++;

        // A fresh query that found no road (negative) is also unknown,
        // never a fabricated duration.
        NextStopBar noRoad = NextStopBar.of(
            List.of("西湖", "雷峰塔"),
            List.of(new NextStopBar.Leg(Boolean.TRUE, -1)));
        if (!noRoad.summary.contains("用时未知"))
            throw new AssertionError("no-road summary: " + noRoad.summary);
        cases++;

        // Driving leg label and hour formatting stay in expanded rows.
        NextStopBar drive = NextStopBar.of(
            List.of("西湖", "机场"),
            List.of(new NextStopBar.Leg(Boolean.FALSE, 3900)));
        if (!drive.expandedRows().get(1).contains("驾车")
                || !drive.expandedRows().get(1).contains("1 小时 5 分钟"))
            throw new AssertionError("drive row: " + drive.expandedRows());
        cases++;

        // Single stop: it is the next stop, with no leg time to claim.
        NextStopBar single = NextStopBar.of(List.of("西湖"), List.of());
        check("single next", "西湖", single.nextStop);
        check("single index", 0, single.nextIndex);
        if (!single.summary.contains("用时未知"))
            throw new AssertionError("single summary: " + single.summary);
        cases++;

        // Expanded rows: every stop numbered, leg times between stops,
        // unverified legs marked unknown rather than blank-invented.
        List<String> rows = bar.expandedRows();
        check("rows count", 3, rows.size());
        if (!rows.get(0).contains("1") || !rows.get(0).contains("西湖"))
            throw new AssertionError("row0: " + rows.get(0));
        cases++;
        if (!rows.get(1).contains("25 分钟"))
            throw new AssertionError("row1 leg: " + rows.get(1));
        cases++;
        if (!rows.get(2).contains("用时未知"))
            throw new AssertionError("row2 leg: " + rows.get(2));
        cases++;

        System.out.println("NextStopBarHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (!expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
