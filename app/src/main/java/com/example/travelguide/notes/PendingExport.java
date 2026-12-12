package com.example.travelguide.notes;

/**
 * An export the user started whose file is still being prepared, before
 * the system picker has opened. Pure Java so the ownership rules can be
 * host-tested without Android.
 *
 * <p>The note id is saved with the editor state, so when rotation
 * recreates {@link TravelNotesActivity} during preparation, the new
 * instance re-prepares the same export and opens the picker instead of
 * silently swallowing the tap (issue #218). Once the picker opens, the
 * prepared token takes over as the saved state, as before.
 */
final class PendingExport {
    final String noteId;

    private PendingExport(String noteId) {
        this.noteId = noteId;
    }

    /** Record a started export preparation; null when there is no note. */
    static PendingExport begin(String noteId) {
        return create(noteId);
    }

    /** Recreate from saved editor state, sanitised the same way. */
    static PendingExport restore(String noteId) {
        return create(noteId);
    }

    private static PendingExport create(String noteId) {
        if (noteId == null || noteId.trim().isEmpty()) return null;
        return new PendingExport(noteId);
    }

    /** Whether this export targets the draft now being edited. */
    boolean belongsTo(String draftId) {
        return noteId.equals(draftId);
    }
}
