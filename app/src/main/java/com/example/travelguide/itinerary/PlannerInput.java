package com.example.travelguide.itinerary;

/**
 * Planner composer text, normalised before it may replace the
 * current draft. Pure Java so the blank rules can be host-tested
 * without Android.
 *
 * <p>{@code String.trim()} strips only characters up to U+0020, so
 * full-width spaces (U+3000) from a Chinese IME looked like a real
 * preference: the chat cleared the previous unsaved draft and map
 * preview, and only then did the backend -- whose trim strips
 * Unicode whitespace -- reject the blank goal (issue #575). Strip
 * the same whitespace here so pure-blank input stops in the
 * composer and real text keeps only its inner spacing.
 */
final class PlannerInput {
    private PlannerInput() { }

    /** The text with surrounding Unicode whitespace removed; never null. */
    static String normalize(String raw) {
        if (raw == null) return "";
        int start = 0;
        int end = raw.length();
        while (start < end) {
            int cp = raw.codePointAt(start);
            if (!blank(cp)) break;
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = raw.codePointBefore(end);
            if (!blank(cp)) break;
            end -= Character.charCount(cp);
        }
        return raw.substring(start, end);
    }

    private static boolean blank(int codePoint) {
        // isWhitespace covers ASCII and most Unicode spaces but
        // excludes the no-break ones; isSpaceChar covers those
        // (U+00A0, U+2007, U+202F, U+3000). U+FEFF is the byte-order
        // mark the backend trim also strips.
        return codePoint == 0xFEFF
            || Character.isWhitespace(codePoint)
            || Character.isSpaceChar(codePoint);
    }
}
