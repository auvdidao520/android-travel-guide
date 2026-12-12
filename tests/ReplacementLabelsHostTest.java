package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Issue #229: the map editor's replacement picker showed two saved
 * places with the same name as identical rows, while picking each row
 * silently saved different coordinates. Display labels must
 * distinguish same-name candidates (address, else coordinates);
 * unique names stay bare. Selection still uses the original stop.
 */
public final class ReplacementLabelsHostTest {
    private static int cases;

    public static void main(String[] args) {
        var west = new ReplacementLabels.Candidate("沙县小吃", "文三路 1 号", 120.2, 30.2);
        var east = new ReplacementLabels.Candidate("沙县小吃", "文三路 99 号", 120.3, 30.2);
        var lake = new ReplacementLabels.Candidate("西湖", "龙井路 1 号", 120.15, 30.25);
        List<String> labels = ReplacementLabels.of(List.of(west, east, lake));
        check("沙县小吃（文三路 1 号）", labels.get(0));
        check("沙县小吃（文三路 99 号）", labels.get(1));
        check("西湖", labels.get(2));

        // Same name and no address: coordinates distinguish the rows.
        var noAddrA = new ReplacementLabels.Candidate("沙县小吃", "", 120.2, 30.2);
        var noAddrB = new ReplacementLabels.Candidate("沙县小吃", null, 120.3, 30.2);
        List<String> coordLabels = ReplacementLabels.of(List.of(noAddrA, noAddrB));
        if (coordLabels.get(0).equals(coordLabels.get(1))
                || !coordLabels.get(0).contains("120.20000")
                || !coordLabels.get(1).contains("120.30000"))
            throw new AssertionError("coordinate labels must differ: " + coordLabels);
        cases++;

        // Same name and same address text: coordinates break the tie.
        var sameAddrA = new ReplacementLabels.Candidate("沙县小吃", "文三路", 120.2, 30.2);
        var sameAddrB = new ReplacementLabels.Candidate("沙县小吃", "文三路", 120.3, 30.2);
        List<String> tieLabels = ReplacementLabels.of(List.of(sameAddrA, sameAddrB));
        if (tieLabels.get(0).equals(tieLabels.get(1)))
            throw new AssertionError("same-address labels must differ: " + tieLabels);
        cases++;

        check(List.of(), ReplacementLabels.of(List.of()));
        System.out.println("ReplacementLabelsHostTest: " + cases + " cases passed");
    }

    private static void check(Object expected, Object actual) {
        cases++;
        if (!expected.equals(actual))
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
    }
}
