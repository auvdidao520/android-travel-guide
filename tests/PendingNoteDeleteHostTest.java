package com.example.travelguide.notes;

/**
 * Regression for issue #160: confirming a note deletion only set the old
 * activity instance busy and reported back to that instance. Rotating
 * before the background delete finished recreated an editable editor for
 * the already-deleted note, and saving re-inserted the same id because
 * the store treated a missing row as a brand-new note.
 *
 * The confirmed deletion must therefore be part of the saved state so
 * the recreated editor finishes it (idempotently) instead of offering
 * save, and the store must refuse to resurrect an existing note whose
 * row is gone while ordinary new-note saves still insert.
 */
public final class PendingNoteDeleteHostTest {
    private static int cases;

    public static void main(String[] args) {
        // A confirmed deletion names exactly the open note.
        PendingNoteDelete confirmed = PendingNoteDelete.begin("note-1");
        equal("note-1", confirmed.noteId);
        equal(true, confirmed.belongsTo("note-1"));
        equal(false, confirmed.belongsTo("note-2"));
        equal(false, confirmed.belongsTo(null));
        cases++;

        // Rotation: the pending deletion round-trips through saved state
        // and still belongs to the restored draft, so the new instance
        // re-runs the (idempotent) delete instead of enabling save.
        PendingNoteDelete rotated = PendingNoteDelete.restore(confirmed.noteId);
        equal("note-1", rotated.noteId);
        equal(true, rotated.belongsTo("note-1"));
        cases++;

        // A damaged bundle cannot invent a deletion target.
        equal(null, PendingNoteDelete.begin(null));
        equal(null, PendingNoteDelete.begin(""));
        equal(null, PendingNoteDelete.begin("  "));
        equal(null, PendingNoteDelete.restore(null));
        cases++;

        // Store write decision: updating an existing note whose row was
        // deleted is GONE, never an insert that resurrects the same id.
        equal(NoteRules.Write.GONE, NoteRules.write(true, 0));
        equal(NoteRules.Write.UPDATE, NoteRules.write(true, 1));
        cases++;

        // Ordinary new notes still insert, and a retried new-note save
        // whose first write already landed updates that row.
        equal(NoteRules.Write.INSERT, NoteRules.write(false, 0));
        equal(NoteRules.Write.UPDATE, NoteRules.write(false, 1));
        cases++;

        System.out.println("PendingNoteDeleteHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
