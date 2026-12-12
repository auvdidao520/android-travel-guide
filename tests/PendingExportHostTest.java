package com.example.travelguide.notes;

/**
 * Regression for issue #218: tapping 导出游记 and rotating while the
 * export file was still being prepared (system picker not yet shown)
 * silently swallowed the export -- the old instance discarded its
 * prepared token and the recreated instance had nothing to resume, so
 * no picker and no message appeared. The preparing note id must be
 * part of the saved state so the recreated instance re-prepares the
 * same export and opens the picker.
 */
public final class PendingExportHostTest {
    private static int cases;

    public static void main(String[] args) {
        // The preparing export round-trips through saved state and still
        // belongs to the same note, not to another one.
        PendingExport preparing = PendingExport.begin("note-1");
        PendingExport rotated = PendingExport.restore(preparing.noteId);
        check("note-1".equals(rotated.noteId), "preparing note id survives recreation");
        check(rotated.belongsTo("note-1"), "restored export belongs to its note");
        check(!rotated.belongsTo("note-2"), "restored export does not belong to another note");
        check(!rotated.belongsTo(null), "restored export does not belong to no note");
        cases++;

        // Rotating twice while preparing keeps the same pending export.
        PendingExport rotatedBack = PendingExport.restore(rotated.noteId);
        check("note-1".equals(rotatedBack.noteId), "second recreation keeps the export");
        cases++;

        // Nothing preparing means nothing to resume.
        check(PendingExport.begin(null) == null, "no note means no pending export");
        check(PendingExport.restore(null) == null, "no saved export means nothing to resume");
        check(PendingExport.restore("  ") == null, "blank saved export means nothing to resume");
        cases++;

        System.out.println("PendingExportHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
