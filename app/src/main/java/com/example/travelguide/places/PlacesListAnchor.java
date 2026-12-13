package com.example.travelguide.places;

import java.util.List;

/**
 * The place being browsed in the results list (issue #701).
 * Scrolling down the search results or the saved-marks list and
 * rotating recreated the page at the list top: only the query
 * conditions rode the saved state, and the dynamic ScrollView
 * has no stable id for Android's automatic view-state saving.
 * Pure Java so the resolve rules can be host-tested, mirroring
 * the notes list anchor (#657).
 *
 * <p>The anchor is the place at the viewport top when state was
 * saved -- its id, its index, and its offset from the viewport
 * top. After the reload renders, the list scrolls so that place
 * sits at the same offset; if the list changed it is found by
 * id, and if it is gone the place now at its old index -- the
 * nearest surviving neighbour -- takes its place, clamped to
 * the list bounds.
 */
final class PlacesListAnchor {
    final String placeId;
    final int index;
    final int offset;

    private PlacesListAnchor(String placeId, int index, int offset) {
        this.placeId = placeId;
        this.index = index;
        this.offset = offset;
    }

    static PlacesListAnchor of(String placeId, int index, int offset) {
        return new PlacesListAnchor(placeId, index, offset);
    }

    static PlacesListAnchor none() {
        return new PlacesListAnchor(null, -1, 0);
    }

    /** Restore from saved state; a missing/blank id means no anchor. */
    static PlacesListAnchor restore(String placeId, int index,
                                    int offset) {
        return placeId == null || placeId.trim().isEmpty()
            ? none() : of(placeId, index, offset);
    }

    boolean isActive() {
        return placeId != null && !placeId.trim().isEmpty();
    }

    /**
     * Row currently at the viewport top while browsing: the first
     * row whose bottom is still below {@code scrollY}, so a
     * half-scrolled row anchors the neighbourhood. Past the last
     * row's bottom the last row stands; no rows, no anchor.
     */
    static int visibleIndex(int[] rowBottoms, int scrollY) {
        if (rowBottoms == null || rowBottoms.length == 0) return -1;
        for (int i = 0; i < rowBottoms.length; i++)
            if (rowBottoms[i] > scrollY) return i;
        return rowBottoms.length - 1;
    }

    /**
     * Index to scroll to in {@code ids}, or -1 when there is
     * nothing to restore. Exact id wins wherever it moved;
     * otherwise the old index, clamped, picks the neighbour.
     */
    int resolveIndex(List<String> ids) {
        if (!isActive() || ids == null || ids.isEmpty()) return -1;
        int exact = ids.indexOf(placeId);
        if (exact >= 0) return exact;
        return Math.max(0, Math.min(index, ids.size() - 1));
    }
}
