package com.example.travelguide.places;

import java.util.List;

/**
 * Regression for issue #701: scrolling down the place search
 * results (or the saved-marks list) and rotating recreated
 * PlacesActivity at the list top -- only the query conditions
 * rode the saved state, never the browsing position, and the
 * dynamic ScrollView has no stable id for Android's automatic
 * view-state saving. The anchor is the place at the viewport top
 * (id, index, offset), resolved by id after the reload so a
 * changed list still lands on the same place or its nearest
 * surviving neighbour.
 */
public final class PlacesListAnchorHostTest {
    private static int cases;

    public static void main(String[] args) {
        // The row at the viewport top anchors the neighbourhood,
        // including a half-scrolled row.
        int[] bottoms = {100, 260, 420, 580};
        equal(0, PlacesListAnchor.visibleIndex(bottoms, 0));
        equal(1, PlacesListAnchor.visibleIndex(bottoms, 100));
        equal(2, PlacesListAnchor.visibleIndex(bottoms, 300));
        // Past the last row's bottom the last row stands; no rows,
        // no anchor.
        equal(3, PlacesListAnchor.visibleIndex(bottoms, 9999));
        equal(-1, PlacesListAnchor.visibleIndex(new int[0], 0));
        equal(-1, PlacesListAnchor.visibleIndex(null, 0));
        cases++;

        // Same list after rotation: the anchor place resolves to
        // itself with its captured offset.
        PlacesListAnchor anchor = PlacesListAnchor.of("p3", 2, -40);
        equal(true, anchor.isActive());
        equal(2, anchor.resolveIndex(List.of("p1", "p2", "p3", "p4")));
        equal(-40, anchor.offset);
        cases++;

        // The list changed under the reload: the place is found by
        // id wherever it moved.
        equal(0, anchor.resolveIndex(List.of("p3", "p1")));
        cases++;

        // The place is gone: the row now at its old index -- the
        // nearest surviving neighbour -- takes its place, clamped.
        equal(2, anchor.resolveIndex(List.of("p1", "p2", "p4")));
        equal(0, anchor.resolveIndex(List.of("p9")));
        cases++;

        // No anchor (fresh page, blank saved id) resolves nowhere.
        equal(false, PlacesListAnchor.none().isActive());
        equal(-1, PlacesListAnchor.none()
            .resolveIndex(List.of("p1")));
        equal(false, PlacesListAnchor.restore(" ", 2, 0).isActive());
        equal(false, PlacesListAnchor.restore(null, 2, 0).isActive());
        equal(-1, anchor.resolveIndex(List.of()));
        cases++;

        System.out.println("PlacesListAnchorHostTest: " + cases
            + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null
                : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected
                + "> but was <" + actual + ">");
        }
    }
}
