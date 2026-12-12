package com.example.travelguide.notes;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * A note save the user submitted whose background write may not have
 * finished. Pure Java so the snapshot and ownership rules can be
 * host-tested without Android.
 *
 * <p>The submitted content is saved with the editor state, so when
 * rotation recreates {@link TravelNotesActivity} before the write
 * lands, the new instance re-runs the same idempotent save and returns
 * to the list instead of restoring an editable editor that still
 * treats the already-submitted content as unsaved changes (issue
 * #193). Re-running is safe for both kinds of note: a new note whose
 * first write landed updates that row, and an existing note updates
 * the same row (or reports it deleted, never revives it).
 */
final class PendingNoteSave {
    final String noteId;
    final boolean existing;
    final String title;
    final String body;
    /** Linked place id/label, both null when the note has no place. */
    final String pinId;
    final String pinLabel;
    final ArrayList<String> photos;

    private PendingNoteSave(String noteId, boolean existing, String title, String body,
                            String pinId, String pinLabel, ArrayList<String> photos) {
        this.noteId = noteId;
        this.existing = existing;
        this.title = title;
        this.body = body;
        this.pinId = pinId;
        this.pinLabel = pinLabel;
        this.photos = photos;
    }

    /** Record a submitted save; null when there is no note to save. */
    static PendingNoteSave begin(String noteId, boolean existing, String title, String body,
                                 String pinId, String pinLabel, List<String> photos) {
        return create(noteId, existing, title, body, pinId, pinLabel, photos);
    }

    /** Recreate from saved editor state, sanitised the same way. */
    static PendingNoteSave restore(String noteId, boolean existing, String title, String body,
                                   String pinId, String pinLabel, List<String> photos) {
        return create(noteId, existing, title, body, pinId, pinLabel, photos);
    }

    private static PendingNoteSave create(String noteId, boolean existing, String title,
                                          String body, String pinId, String pinLabel,
                                          List<String> photos) {
        if (noteId == null || noteId.trim().isEmpty() || title == null || body == null) {
            return null;
        }
        boolean linked = pinId != null && !pinId.trim().isEmpty()
                && pinLabel != null && !pinLabel.trim().isEmpty();
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (photos != null) {
            for (String id : photos) {
                if (id != null && !id.trim().isEmpty()) unique.add(id);
            }
        }
        return new PendingNoteSave(noteId, existing, title, body,
                linked ? pinId : null, linked ? pinLabel : null, new ArrayList<>(unique));
    }

    /** Whether this save targets the draft now being edited. */
    boolean belongsTo(String draftId) {
        return noteId.equals(draftId);
    }
}
