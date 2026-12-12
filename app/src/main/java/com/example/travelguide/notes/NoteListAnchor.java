package com.example.travelguide.notes;

import java.util.List;

/**
 * The note that was opened from the list (issue #489). The editor
 * and the list share one ScrollView, and opening a note resets it
 * to the top so the detail starts at its beginning; without an
 * anchor, closing the editor rebuilt the list at the top too, and
 * reading neighbouring old notes meant scrolling down again every
 * time. Pure Java so the resolve rules can be host-tested.
 *
 * <p>The anchor is the opened note's id plus its offset from the
 * viewport top when it was tapped. On return the list scrolls so
 * that note sits at the same offset; if it moved (edited to the
 * top, or newer notes arrived) it is found by id, and if it was
 * deleted the note now at its old index -- the nearest surviving
 * neighbour -- takes its place, clamped to the list bounds.
 */
final class NoteListAnchor {
    final String noteId;
    final int index;
    final int offset;

    private NoteListAnchor(String noteId, int index, int offset) {
        this.noteId = noteId;
        this.index = index;
        this.offset = offset;
    }

    static NoteListAnchor of(String noteId, int index, int offset) {
        return new NoteListAnchor(noteId, index, offset);
    }

    static NoteListAnchor none() {
        return new NoteListAnchor(null, -1, 0);
    }

    /** Restore from saved state; a missing/blank id means no anchor. */
    static NoteListAnchor restore(String noteId, int index, int offset) {
        return noteId == null || noteId.trim().isEmpty()
            ? none() : of(noteId, index, offset);
    }

    boolean isActive() {
        return noteId != null && !noteId.trim().isEmpty();
    }

    /**
     * Index to scroll to in {@code ids} (newest first), or -1 when
     * there is nothing to restore. Exact id wins wherever it moved;
     * otherwise the old index, clamped, picks the neighbour.
     */
    /**
     * Row currently at the viewport top while browsing (#657):
     * the first row whose bottom is still below {@code scrollY},
     * so a half-scrolled row anchors the neighbourhood. Past the
     * last row's bottom the last row stands; no rows, no anchor.
     */
    static int visibleIndex(int[] rowBottoms, int scrollY) {
        if (rowBottoms == null || rowBottoms.length == 0) return -1;
        for (int i = 0; i < rowBottoms.length; i++)
            if (rowBottoms[i] > scrollY) return i;
        return rowBottoms.length - 1;
    }

    int resolveIndex(List<String> ids) {
        if (!isActive() || ids == null || ids.isEmpty()) return -1;
        int exact = ids.indexOf(noteId);
        if (exact >= 0) return exact;
        return Math.max(0, Math.min(index, ids.size() - 1));
    }
}
