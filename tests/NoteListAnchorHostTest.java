package com.example.travelguide.notes;

import java.util.List;

/**
 * Regression for issue #489: opening an older note from the list,
 * viewing it without changes, and returning restarted the list at
 * the top, so reading neighbouring old notes meant scrolling down
 * again every time. Closing the editor must restore the opened
 * note's place in the list (anchored by id, with its viewport
 * offset), or the nearest surviving neighbour when the list changed
 * meanwhile. The detail itself still opens from the top.
 */
public final class NoteListAnchorHostTest {
    private static int cases;

    public static void main(String[] args) {
        List<String> ids = List.of("n5", "n4", "n3", "n2", "n1");

        // Unchanged list: back to the opened note at the same offset.
        NoteListAnchor anchor = NoteListAnchor.of("n3", 2, 140);
        check("opened note restored", 2, anchor.resolveIndex(ids));
        check("viewport offset kept", 140, anchor.offset);
        cases++;

        // The note was edited and moved to the top (newest first):
        // found by id, not by its stale index.
        check("edited note found by id", 0,
            anchor.resolveIndex(List.of("n3", "n5", "n4", "n2", "n1")));
        cases++;

        // A new note arrived meanwhile: the opened note shifted down
        // one row and is still found by id.
        check("shifted note found by id", 3,
            anchor.resolveIndex(List.of("n6", "n5", "n4", "n3", "n2", "n1")));
        cases++;

        // The opened note was deleted: fall back to the note now at
        // its old position (the next older neighbour).
        check("deleted note falls to neighbour", 2,
            anchor.resolveIndex(List.of("n5", "n4", "n2", "n1")));
        cases++;

        // Everything below was deleted too: clamp to the last row.
        check("shrunk list clamps to last row", 1,
            anchor.resolveIndex(List.of("n5", "n4")));
        cases++;

        // No anchor (fresh list, new-note flow): no restore, top.
        check("no anchor no restore", -1, NoteListAnchor.none().resolveIndex(ids));
        check("empty list no restore", -1, anchor.resolveIndex(List.of()));
        check("null list no restore", -1, anchor.resolveIndex(null));
        cases++;

        // Saved-state round trip (rotation while the editor is open):
        // id/index/offset survive; a missing id is no anchor.
        NoteListAnchor restored = NoteListAnchor.restore("n3", 2, 140);
        check("restored anchor resolves", 2, restored.resolveIndex(ids));
        check("missing id is no anchor", -1,
            NoteListAnchor.restore(null, 2, 140).resolveIndex(ids));
        check("blank id is no anchor", -1,
            NoteListAnchor.restore("  ", 2, 140).resolveIndex(ids));
        cases++;

        System.out.println("NoteListAnchorHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
