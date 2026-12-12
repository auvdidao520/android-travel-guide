package com.example.travelguide.notes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * A photo selection whose copies are still being imported into a note
 * draft. Pure Java so the cap, de-duplication and draft-ownership rules
 * can be host-tested without Android.
 *
 * <p>The selection (source URIs as strings) is saved with the editor
 * state, so when rotation recreates {@link TravelNotesActivity} before
 * the background copy finishes, the new instance imports the same URIs
 * into the same draft instead of the old instance discarding the result
 * (issue #157). Copies made by a destroyed instance are still cleaned
 * up by that instance; only the surviving instance attaches its copies,
 * exactly once.
 */
final class PendingPhotoImport {
    final String draftId;
    final ArrayList<String> uris;
    /** Free photo slots when the selection was made. */
    final int slots;
    /** The selection held more photos than the draft had room for. */
    final boolean overflow;

    private PendingPhotoImport(String draftId, ArrayList<String> uris, int slots,
                               boolean overflow) {
        this.draftId = draftId;
        this.uris = uris;
        this.slots = slots;
        this.overflow = overflow;
    }

    /** Whether successes have filled every free slot (#217). */
    boolean full(int addedCount) {
        return addedCount >= slots;
    }

    /**
     * Start importing {@code selected} into a draft that already holds
     * {@code existingPhotos} of at most {@code maxPhotos}. Duplicates and
     * blanks drop out. Candidates beyond the free slots are kept as
     * fallbacks: a photo that fails to read must not spend a slot, so
     * the next candidate is still attempted (#217). The candidate list
     * stays bounded so a huge selection cannot bloat saved state.
     * Returns null when there is nothing to import.
     */
    static PendingPhotoImport begin(String draftId, List<String> selected,
                                    int existingPhotos, int maxPhotos) {
        int slots = maxPhotos - Math.max(0, existingPhotos);
        if (slots <= 0) return null;
        return create(draftId, selected, slots,
            candidateLimit(existingPhotos, maxPhotos), false);
    }

    /**
     * How many picker candidates may be handed to the importer: the
     * free slots plus a bounded fallback pool, so a photo that fails
     * to read (or duplicates one already present) does not spend a
     * slot and a later candidate can still fill it (#217/#352). The
     * picker hand-off must keep this whole pool; truncating earlier
     * drops candidates the importer would have kept (#403).
     */
    static int candidateLimit(int existingPhotos, int maxPhotos) {
        int slots = maxPhotos - Math.max(0, existingPhotos);
        return slots <= 0 ? 0 : maxPhotos + slots;
    }

    /**
     * Recreate from saved editor state. The saved list holds candidates
     * (fallbacks included) plus the free-slot count; both are sanitised
     * again and bounded, so a damaged bundle cannot overfill a draft.
     */
    static PendingPhotoImport restore(String draftId, List<String> uris,
                                      boolean overflow, int maxPhotos, int slots) {
        int boundedSlots = slots <= 0 ? maxPhotos : Math.min(slots, maxPhotos);
        return create(draftId, uris, boundedSlots, 2 * maxPhotos, overflow);
    }

    private static PendingPhotoImport create(String draftId, List<String> selected,
                                             int slots, int candidateLimit, boolean overflow) {
        if (draftId == null || draftId.isEmpty() || selected == null
                || slots <= 0 || candidateLimit <= 0) {
            return null;
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String uri : selected) {
            if (uri != null && !uri.trim().isEmpty()) unique.add(uri);
        }
        if (unique.isEmpty()) return null;
        ArrayList<String> kept = new ArrayList<>();
        for (String uri : unique) {
            if (kept.size() >= candidateLimit) break;
            kept.add(uri);
        }
        return new PendingPhotoImport(draftId, kept, slots,
                overflow || unique.size() > slots);
    }

    /** Whether this selection belongs to the draft now being edited. */
    boolean belongsTo(String otherDraftId) {
        return draftId.equals(otherDraftId);
    }

    /** Outcome of attaching finished copies to a draft's photo list. */
    static final class Attach {
        /** The draft's photos after attaching, in display order. */
        final ArrayList<String> photos;
        /** New copies that did not fit and must be cleaned up. */
        final ArrayList<String> discarded;

        Attach(ArrayList<String> photos, ArrayList<String> discarded) {
            this.photos = photos;
            this.discarded = discarded;
        }
    }

    /**
     * Attach imported copy ids to {@code currentPhotos} without exceeding
     * {@code maxPhotos} and without attaching the same copy twice. A copy
     * already in the draft is kept, never discarded: cleanup would delete
     * the file the draft still references.
     */
    Attach attach(List<String> currentPhotos, List<String> addedIds, int maxPhotos) {
        ArrayList<String> photos = new ArrayList<>();
        if (currentPhotos != null) {
            for (String id : currentPhotos) {
                if (id != null && !photos.contains(id)) photos.add(id);
            }
        }
        ArrayList<String> discarded = new ArrayList<>();
        if (addedIds != null) {
            for (String id : addedIds) {
                if (id == null || photos.contains(id)) continue;
                if (photos.size() >= maxPhotos) discarded.add(id);
                else photos.add(id);
            }
        }
        return new Attach(photos, discarded);
    }

    /**
     * Whether one freshly copied photo's content is already present
     * (in the draft or kept earlier in this batch), checked as the
     * copy lands. Re-picking the same source file in a later picker
     * round mints a new internal id, so the private copy's content
     * fingerprint is the identity that survives re-picking (#220),
     * and no source URI is kept. Checked per copy, as the
     * copy lands (#352). The import loop must ask per copy, before
     * the copy spends a free slot: de-duplicating only after the
     * loop stopped at the slot cap meant a duplicate picked first
     * spent the last slot and a later new photo was never read.
     * An unknown (null/blank) fingerprint is not a duplicate.
     */
    static boolean alreadyPresent(java.util.Set<String> presentFingerprints,
                                  String fingerprint) {
        return presentFingerprints != null && fingerprint != null
                && !fingerprint.trim().isEmpty()
                && presentFingerprints.contains(fingerprint);
    }
}
