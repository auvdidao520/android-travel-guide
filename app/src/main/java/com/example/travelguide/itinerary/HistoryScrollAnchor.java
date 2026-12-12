package com.example.travelguide.itinerary;

import java.util.List;

/**
 * The history record that was visible when the page was recreated
 * (issue #488). The expanded loaded range already survives rotation
 * (#239); this anchor also restores <em>where</em> in that range the
 * user was looking, instead of restarting at the top. Pure Java so
 * the resolve rules can be host-tested without Android.
 *
 * <p>The anchor is the visible record's id plus its offset from the
 * viewport top (negative when partly scrolled past), so a different
 * screen size still lands on the same record. If that record is
 * gone, the record now at its old index -- the nearest surviving
 * neighbour -- takes its place, clamped to the list bounds.
 */
final class HistoryScrollAnchor {
    final long tripId;
    final int index;
    final int offset;

    private HistoryScrollAnchor(long tripId, int index, int offset) {
        this.tripId = tripId;
        this.index = index;
        this.offset = offset;
    }

    static HistoryScrollAnchor of(long tripId, int index, int offset) {
        return new HistoryScrollAnchor(tripId, index, offset);
    }

    static HistoryScrollAnchor none() {
        return new HistoryScrollAnchor(-1, -1, 0);
    }

    /** Restore from saved state; a missing id means no anchor. */
    static HistoryScrollAnchor restore(long tripId, int index, int offset) {
        return tripId < 0 ? none() : of(tripId, index, offset);
    }

    boolean isActive() {
        return tripId >= 0;
    }

    /**
     * Index to scroll to in {@code ids} (newest first), or -1 when
     * there is nothing to restore. Exact id wins wherever it moved;
     * otherwise the old index, clamped, picks the neighbour.
     */
    int resolveIndex(List<Long> ids) {
        if (!isActive() || ids == null || ids.isEmpty()) return -1;
        int exact = ids.indexOf(tripId);
        if (exact >= 0) return exact;
        return Math.max(0, Math.min(index, ids.size() - 1));
    }
}
