package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Regression for issue #488: history had 61+ trips loaded, the user
 * scrolled to an old record, and rotation kept the loaded range but
 * restarted the list at the top. Recreation must restore the record
 * that was visible (anchored by id, with its viewport offset), or
 * the nearest surviving neighbour when records changed meanwhile --
 * without re-paging the already expanded range.
 */
public final class HistoryScrollAnchorHostTest {
    private static int cases;

    public static void main(String[] args) {
        List<Long> ids = List.of(61L, 60L, 59L, 58L, 57L);

        // Same records after recreation: back to the same record.
        HistoryScrollAnchor anchor = HistoryScrollAnchor.of(59L, 2, -120);
        check("same record restored", 2, anchor.resolveIndex(ids));
        check("viewport offset kept", -120, anchor.offset);
        cases++;

        // A newer trip arrived meanwhile: the anchored record moved
        // down one row and is still found by id, not by stale index.
        check("moved record found by id", 3,
            anchor.resolveIndex(List.of(62L, 61L, 60L, 59L, 58L, 57L)));
        cases++;

        // The anchored record was deleted: fall back to the record
        // now occupying its old position (the next older neighbour).
        check("deleted record falls to neighbour", 2,
            anchor.resolveIndex(List.of(61L, 60L, 58L, 57L)));
        cases++;

        // Everything below was deleted too: clamp to the last row
        // instead of scrolling past the end or back to the top.
        check("shrunk list clamps to last row", 1,
            anchor.resolveIndex(List.of(61L, 60L)));
        cases++;

        // No anchor (first open, or nothing was visible): no restore.
        check("no anchor no restore", -1,
            HistoryScrollAnchor.none().resolveIndex(ids));
        check("empty list no restore", -1, anchor.resolveIndex(List.of()));
        check("null list no restore", -1, anchor.resolveIndex(null));
        cases++;

        // Saved-state round trip: id/index/offset survive, and a
        // missing id restores as no anchor rather than a bogus row.
        HistoryScrollAnchor restored = HistoryScrollAnchor.restore(59L, 2, -120);
        check("restored anchor resolves", 2, restored.resolveIndex(ids));
        check("missing id is no anchor", -1,
            HistoryScrollAnchor.restore(-1L, 2, -120).resolveIndex(ids));
        cases++;

        System.out.println("HistoryScrollAnchorHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
