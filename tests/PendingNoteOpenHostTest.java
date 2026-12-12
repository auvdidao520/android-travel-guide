package com.example.travelguide.notes;

/**
 * Regression for issue #257: opening one note straight from 「我的」
 * and rotating before the read finished recreated the activity with a
 * non-null Bundle, and only a first launch read the open target from
 * the Intent, so the recreated page landed on the list and lost the
 * chosen note. The pending target is pure state: it is recorded when
 * the open starts, restored from saved state only while no editor
 * draft exists yet, and never resurrects a blank or already-open
 * target (so rotation after closing the editor does not reopen it).
 */
public final class PendingNoteOpenHostTest {
    private static int cases;

    public static void main(String[] args) {
        PendingNoteOpen pending = PendingNoteOpen.begin("note-1");
        check("begin keeps id", "note-1", pending.noteId);
        check("blank begin is none", null, PendingNoteOpen.begin("  "));
        check("null begin is none", null, PendingNoteOpen.begin(null));

        // Recreated before the read landed: same target resumes.
        PendingNoteOpen restored = PendingNoteOpen.restore("note-1", false);
        check("restore keeps id", "note-1", restored.noteId);
        // Draft already restored means the open completed; do not
        // open the same note again over the editor.
        check("restore over draft is none", null,
            PendingNoteOpen.restore("note-1", true));
        check("restore blank is none", null, PendingNoteOpen.restore("", false));
        check("restore null is none", null, PendingNoteOpen.restore(null, false));

        System.out.println("PendingNoteOpenHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
