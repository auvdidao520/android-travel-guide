package com.example.travelguide.notes;

/**
 * Issue #822: a restored editor selection is clamped to the text
 * that actually came back -- never moved to another passage, never
 * out of range, and a reversed pair is normalized.
 */
final class EditorSelectionHostTest {
    private static int assertions;

    public static void main(String[] args) {
        check(java.util.Arrays.equals(
                EditorSelection.clamp(700, 730, 975), new int[]{700, 730}),
            "in-range selection is kept exactly");
        check(java.util.Arrays.equals(
                EditorSelection.clamp(700, 730, 720), new int[]{700, 720}),
            "end past shorter restored text clamps to its end");
        check(java.util.Arrays.equals(
                EditorSelection.clamp(900, 950, 720), new int[]{720, 720}),
            "selection beyond restored text collapses at its end");
        check(java.util.Arrays.equals(
                EditorSelection.clamp(730, 700, 975), new int[]{700, 730}),
            "reversed pair is normalized");
        check(java.util.Arrays.equals(
                EditorSelection.clamp(-5, 10, 975), new int[]{0, 10}),
            "negative start clamps to zero");
        check(java.util.Arrays.equals(
                EditorSelection.clamp(3, 3, 0), new int[]{0, 0}),
            "empty text collapses to zero");
        System.out.println("EditorSelectionHostTest: " + assertions + " assertions passed");
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
