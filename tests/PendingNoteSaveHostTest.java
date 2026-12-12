package com.example.travelguide.notes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Regression for issue #193: tapping save only set the old activity
 * instance busy and reported back to that instance. Rotating before the
 * background write finished recreated an editable editor whose dirty
 * baseline was still the pre-save original, so already-written content
 * was offered as "放弃未保存的修改？".
 *
 * The submitted save must therefore be part of the saved state so the
 * recreated editor finishes it (idempotently) and returns to the list,
 * for both a brand-new note and an existing one. A failed write clears
 * the pending save and leaves the editor retryable.
 */
public final class PendingNoteSaveHostTest {
    private static int cases;

    public static void main(String[] args) {
        // A submitted new-note save carries the exact submitted content.
        List<String> photos = new ArrayList<>(Arrays.asList("photo-1"));
        PendingNoteSave submitted = PendingNoteSave.begin(
                "note-1", false, "西湖", "正文", "pin-1", "西湖", photos);
        equal("note-1", submitted.noteId);
        equal(false, submitted.existing);
        equal("西湖", submitted.title);
        equal("正文", submitted.body);
        equal("pin-1", submitted.pinId);
        equal("西湖", submitted.pinLabel);
        equal(Arrays.asList("photo-1"), submitted.photos);
        equal(true, submitted.belongsTo("note-1"));
        equal(false, submitted.belongsTo("note-2"));
        equal(false, submitted.belongsTo(null));
        cases++;

        // The snapshot is detached from the draft's live photo list.
        photos.add("photo-2");
        equal(Arrays.asList("photo-1"), submitted.photos);
        cases++;

        // Rotation: the pending save round-trips through saved state and
        // still belongs to the restored draft, so the new instance
        // re-runs the (idempotent) write instead of prompting to discard
        // content that was already submitted.
        PendingNoteSave rotated = PendingNoteSave.restore(
                submitted.noteId, submitted.existing, submitted.title, submitted.body,
                submitted.pinId, submitted.pinLabel, submitted.photos);
        equal("note-1", rotated.noteId);
        equal(false, rotated.existing);
        equal("西湖", rotated.title);
        equal("正文", rotated.body);
        equal(Arrays.asList("photo-1"), rotated.photos);
        equal(true, rotated.belongsTo("note-1"));
        cases++;

        // An existing note keeps its identity, so a re-run updates the
        // same row and a deleted row still reports GONE, never revives.
        PendingNoteSave edit = PendingNoteSave.restore(
                "note-9", true, "新标题", "新正文", null, null, null);
        equal(true, edit.existing);
        equal(null, edit.pinId);
        equal(null, edit.pinLabel);
        equal(new ArrayList<>(), edit.photos);
        equal(NoteRules.Write.UPDATE, NoteRules.write(edit.existing, 1));
        equal(NoteRules.Write.GONE, NoteRules.write(edit.existing, 0));
        cases++;

        // A retried new-note save whose first write already landed
        // updates that row instead of inserting a duplicate.
        equal(NoteRules.Write.INSERT, NoteRules.write(submitted.existing, 0));
        equal(NoteRules.Write.UPDATE, NoteRules.write(submitted.existing, 1));
        cases++;

        // A damaged bundle cannot invent a save target or content:
        // blank ids and null text drop out, blank photos are removed.
        equal(null, PendingNoteSave.begin(null, false, "t", "b", null, null, null));
        equal(null, PendingNoteSave.begin("  ", false, "t", "b", null, null, null));
        equal(null, PendingNoteSave.restore("note-1", false, null, "b", null, null, null));
        equal(null, PendingNoteSave.restore("note-1", false, "t", null, null, null, null));
        PendingNoteSave cleaned = PendingNoteSave.restore("note-1", false, "t", "b",
                " ", "label", Arrays.asList("photo-1", "", null, "photo-1"));
        equal(null, cleaned.pinId);
        equal(null, cleaned.pinLabel);
        equal(Arrays.asList("photo-1"), cleaned.photos);
        cases++;

        System.out.println("PendingNoteSaveHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
