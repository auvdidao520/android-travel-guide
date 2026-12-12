package com.example.travelguide.notes;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Regression for issue #157: photos picked in the note editor were copied
 * on a background thread bound to the old activity instance. Rotating
 * before the copy finished recreated the editor from a snapshot that only
 * held already-attached photos, and the old instance then discarded the
 * finished copies, so the picked photos vanished with no message.
 *
 * The pending selection must therefore be part of the saved state: the
 * recreated editor re-imports the same URIs into the same draft, keeping
 * the photo cap and de-duplication, and never attaches a copy twice.
 */
public final class PendingPhotoImportHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Selection is de-duplicated; candidates beyond the free slots
        // are kept as fallbacks (#217) while picking more than fits is
        // remembered as overflow so the user can be told.
        PendingPhotoImport picked = PendingPhotoImport.begin("draft-1",
                Arrays.asList("content://a", "content://b", "content://a", "content://c"),
                4, 6);
        equal("draft-1", picked.draftId);
        equal(Arrays.asList("content://a", "content://b", "content://c"), picked.uris);
        equal(2, picked.slots);
        equal(true, picked.overflow);
        cases++;

        // Issue #217: one free slot, first pick unreadable, second fine.
        // The second candidate must still be attempted: slots are spent
        // by successes, not by attempts.
        PendingPhotoImport lastSlot = PendingPhotoImport.begin("draft-1",
                Arrays.asList("content://bad", "content://good"), 5, 6);
        equal(1, lastSlot.slots);
        equal(Arrays.asList("content://bad", "content://good"), lastSlot.uris);
        equal(false, lastSlot.full(0));
        equal(true, lastSlot.full(1));
        PendingPhotoImport.Attach filled = lastSlot.attach(
                Arrays.asList("p1", "p2", "p3", "p4", "p5"),
                Arrays.asList("new-good"), 6);
        equal(6, filled.photos.size());
        cases++;

        // Rotation: the pending selection round-trips through saved state
        // and still belongs to the same unsaved draft, not to another one.
        PendingPhotoImport rotated = PendingPhotoImport.restore(
                picked.draftId, picked.uris, picked.overflow, 6, picked.slots);
        equal(picked.uris, rotated.uris);
        equal(true, rotated.overflow);
        equal(true, rotated.belongsTo("draft-1"));
        equal(false, rotated.belongsTo("draft-2"));
        equal(false, rotated.belongsTo(null));
        cases++;

        // Rotating twice (portrait -> landscape -> portrait) while the
        // import is still running keeps the very same pending selection.
        PendingPhotoImport rotatedBack = PendingPhotoImport.restore(
                rotated.draftId, rotated.uris, rotated.overflow, 6, rotated.slots);
        equal(picked.uris, rotatedBack.uris);
        equal(true, rotatedBack.belongsTo("draft-1"));
        cases++;

        // The recreated editor attaches the finished copies to the restored
        // draft, after the photos that were already there.
        PendingPhotoImport.Attach attached = rotated.attach(
                Arrays.asList("old-1", "old-2", "old-3", "old-4"),
                Arrays.asList("new-1", "new-2"), 6);
        equal(Arrays.asList("old-1", "old-2", "old-3", "old-4", "new-1", "new-2"),
                attached.photos);
        equal(Collections.emptyList(), attached.discarded);
        cases++;

        // The cap still holds on attach: copies beyond six are handed back
        // for cleanup instead of entering the draft.
        PendingPhotoImport.Attach capped = rotated.attach(
                Arrays.asList("p1", "p2", "p3", "p4", "p5"),
                Arrays.asList("new-1", "new-2"), 6);
        equal(Arrays.asList("p1", "p2", "p3", "p4", "p5", "new-1"), capped.photos);
        equal(Arrays.asList("new-2"), capped.discarded);
        cases++;

        // A copy that is already in the draft (or repeated in the result)
        // is attached once and never sent to cleanup, which would delete
        // the file the draft still references.
        PendingPhotoImport.Attach deduped = rotated.attach(
                Arrays.asList("old-1"),
                Arrays.asList("old-1", "new-1", "new-1"), 6);
        equal(Arrays.asList("old-1", "new-1"), deduped.photos);
        equal(Collections.emptyList(), deduped.discarded);
        cases++;

        // Nothing to import: no selection, only blanks, a full draft, or a
        // missing draft id all yield no pending import.
        equal(null, PendingPhotoImport.begin("draft-1", Collections.emptyList(), 0, 6));
        equal(null, PendingPhotoImport.begin("draft-1", Arrays.asList(null, "  "), 0, 6));
        equal(null, PendingPhotoImport.begin("draft-1",
                Arrays.asList("content://a"), 6, 6));
        equal(null, PendingPhotoImport.begin(null,
                Arrays.asList("content://a"), 0, 6));
        cases++;

        // A damaged or oversized saved selection is sanitised on restore:
        // blanks and duplicates drop out, candidates stay bounded, and an
        // empty result means there is nothing to recover.
        PendingPhotoImport restored = PendingPhotoImport.restore("draft-1",
                Arrays.asList("content://a", null, "", "content://a", "content://b",
                        "content://c", "content://d", "content://e", "content://f",
                        "content://g"),
                false, 6, 6);
        equal(Arrays.asList("content://a", "content://b", "content://c",
                "content://d", "content://e", "content://f", "content://g"), restored.uris);
        equal(true, restored.overflow);
        equal(null, PendingPhotoImport.restore("draft-1",
                Arrays.asList(null, " "), false, 6, 6));
        equal(null, PendingPhotoImport.restore(null,
                Arrays.asList("content://a"), false, 6, 6));
        equal(null, PendingPhotoImport.restore("draft-1", null, false, 6, 6));
        cases++;

        // A selection that fits exactly is not overflow.
        PendingPhotoImport exact = PendingPhotoImport.begin("draft-1",
                Arrays.asList("content://a", "content://b"), 4, 6);
        equal(false, exact.overflow);
        equal(Arrays.asList("content://a", "content://b"), exact.uris);
        cases++;

        // #220: re-picking the same source file in a later picker round
        // copies it again under a fresh internal id, so id de-duplication
        // alone saved it twice and charged two slots. Content fingerprints
        // of the private copies decide instead: a copy whose content is
        // already in the draft (or earlier in this batch) is dropped for
        // cleanup, never attached; unknown fingerprints are kept.
        PendingPhotoImport.ContentDedup repicked = PendingPhotoImport.dropAlreadyInDraft(
                Arrays.asList("fp-a", "fp-b"),
                Arrays.asList("copy-of-a", "copy-of-c", "another-copy-of-c", "unknown"),
                Arrays.asList("fp-a", "fp-c", "fp-c", null));
        equal(Arrays.asList("copy-of-c", "unknown"), repicked.kept);
        equal(Arrays.asList("copy-of-a", "another-copy-of-c"), repicked.duplicates);
        cases++;

        // #220 control: a genuinely new photo is kept, and empty inputs
        // stay empty.
        PendingPhotoImport.ContentDedup fresh = PendingPhotoImport.dropAlreadyInDraft(
                Arrays.asList("fp-a"), Arrays.asList("copy-of-z"),
                Arrays.asList("fp-z"));
        equal(Arrays.asList("copy-of-z"), fresh.kept);
        equal(Collections.emptyList(), fresh.duplicates);
        equal(Collections.emptyList(), PendingPhotoImport.dropAlreadyInDraft(
                null, null, null).kept);
        cases++;

        System.out.println("PendingPhotoImportHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
