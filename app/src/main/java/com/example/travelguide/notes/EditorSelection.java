package com.example.travelguide.notes;

/**
 * Clamping for a restored editor selection (#822). The selection
 * that rides recreation is re-applied to the text that actually
 * came back: in-range pairs are kept exactly, out-of-range ends
 * clamp to the restored text, and a reversed pair is normalized --
 * the cursor is never moved to a different passage. Pure for host
 * tests.
 */
final class EditorSelection {
    private EditorSelection() {}

    static int[] clamp(int start, int end, int textLength) {
        int length = Math.max(0, textLength);
        int low = Math.min(start, end);
        int high = Math.max(start, end);
        return new int[]{
            Math.max(0, Math.min(low, length)),
            Math.max(0, Math.min(high, length))};
    }
}
