package com.example.travelguide.notes;

/**
 * Regression for issue #344: tapping a note photo and tapping the same
 * thumbnail again while the full image was still loading queued a
 * second load, and each result opened its own dialog -- closing once
 * still left an identical preview. One photo may have at most one
 * loading-or-showing preview; after it closes (or fails), the same
 * photo can be opened again.
 */
public final class PhotoPreviewGateHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Double-tap during load: only the first tap proceeds.
        PhotoPreviewGate gate = new PhotoPreviewGate();
        check(gate.tryBegin("photo-1"), "first tap starts loading");
        check(!gate.tryBegin("photo-1"), "second tap on same photo is ignored while loading");
        cases++;

        // Still showing after load: further taps do not stack a dialog.
        check(!gate.tryBegin("photo-1"), "tap while showing is ignored");
        check(!gate.tryBegin("photo-2"), "another photo does not stack over the preview");
        cases++;

        // Closing once returns to the note and frees the gate, so the
        // same photo can be reopened.
        gate.finish("photo-1");
        check(gate.tryBegin("photo-1"), "same photo reopens after close");
        cases++;

        // A failed load frees the gate the same way.
        gate.finish("photo-1");
        check(gate.tryBegin("photo-2"), "another photo opens after failure");
        cases++;

        // A stale finish for a different photo must not free the
        // preview that is actually loading/showing.
        gate.finish("photo-1");
        check(!gate.tryBegin("photo-1"), "stale finish does not free current preview");
        gate.finish("photo-2");
        check(gate.tryBegin("photo-1"), "current finish frees the gate");
        cases++;

        // No photo id never begins a preview.
        PhotoPreviewGate empty = new PhotoPreviewGate();
        check(!empty.tryBegin(null), "null photo does not begin");
        check(!empty.tryBegin("  "), "blank photo does not begin");
        check(empty.tryBegin("photo-1"), "gate still usable after blank taps");
        cases++;

        System.out.println("PhotoPreviewGateHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
