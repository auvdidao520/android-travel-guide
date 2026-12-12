package com.example.travelguide.notes;

/**
 * A note deletion the user confirmed whose background write may not have
 * finished. Pure Java so the ownership rules can be host-tested without
 * Android.
 *
 * <p>The confirmed note id is saved with the editor state, so when
 * rotation recreates {@link TravelNotesActivity} before the delete
 * lands, the new instance re-runs the same idempotent delete and returns
 * to the list instead of restoring an editable editor whose save would
 * resurrect the deleted record (issue #160).
 */
final class PendingNoteDelete {
    final String noteId;

    private PendingNoteDelete(String noteId) {
        this.noteId = noteId;
    }

    /** Record a confirmed deletion; null when there is no note to delete. */
    static PendingNoteDelete begin(String noteId) {
        return create(noteId);
    }

    /** Recreate from saved editor state, sanitised the same way. */
    static PendingNoteDelete restore(String noteId) {
        return create(noteId);
    }

    private static PendingNoteDelete create(String noteId) {
        if (noteId == null || noteId.trim().isEmpty()) return null;
        return new PendingNoteDelete(noteId);
    }

    /** Whether this deletion targets the draft now being edited. */
    boolean belongsTo(String draftId) {
        return noteId.equals(draftId);
    }
}
