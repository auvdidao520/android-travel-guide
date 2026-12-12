package com.example.travelguide.notes;

/**
 * A direct note open (from 「我的」) whose background read may not have
 * finished. Pure Java so the restore rules can be host-tested without
 * Android, mirroring {@link PendingNoteDelete}.
 *
 * <p>The target id is saved with the activity state, so when rotation
 * recreates {@link TravelNotesActivity} before the read lands and no
 * editor draft exists yet, the new instance resumes opening the same
 * note instead of landing on the list and losing the target
 * (issue #257). Once a draft exists the open has completed and the
 * target is never reopened over the editor.
 */
final class PendingNoteOpen {
    final String noteId;

    private PendingNoteOpen(String noteId) {
        this.noteId = noteId;
    }

    /** Record a direct open as it starts; null when there is no target. */
    static PendingNoteOpen begin(String noteId) {
        return create(noteId);
    }

    /**
     * Recreate from saved state, sanitised the same way. A restored
     * draft means the open already completed, so there is nothing
     * pending to resume.
     */
    static PendingNoteOpen restore(String noteId, boolean hasDraft) {
        return hasDraft ? null : create(noteId);
    }

    private static PendingNoteOpen create(String noteId) {
        if (noteId == null || noteId.trim().isEmpty()) return null;
        return new PendingNoteOpen(noteId);
    }
}
