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

    /**
     * Ordinary newlines as spaces, for the legacy text entry only
     * (#709): its wire rule rejects control characters, and the
     * single-line composer's display transform does not remove a
     * pasted newline from the underlying text, so the preference
     * was rejected locally after begin() had already cleared the
     * previous plan. CRLF counts as one newline. Every other
     * character (tabs included) is left exactly as typed, and the
     * newer entries never see this normalisation.
     */
    static String legacySingleLine(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < text.length()
                        && text.charAt(i + 1) == '\n') i++;
                out.append(' ');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * What the failure bubble may claim about the composer (#757).
     * While a plan is in flight the user can type a different
     * preference; on failure that newer draft is kept, not replaced
     * by the failed request, so a hint keyed only on a non-empty
     * composer would present the new text as the old preference and
     * sending would silently send the new draft. Only a composer
     * that really holds the failed preference (surrounding blanks
     * aside, since submit() normalises them away) may be pointed at
     * as the retry text; a different draft is named as the user's
     * new text, and a blank composer makes no claim at all.
     */
    static String failureHint(String composerText, String failedRequest) {
        return failureHint(composerText, failedRequest, false);
    }

    /**
     * The same hint for a plan the user deliberately stopped, or
     * cancelled waiting for (#853): the preference stays editable,
     * but the bubble must not nudge the user to immediately retry
     * the very thing they just stopped. A newer draft is still
     * named as new; ordinary failures keep the retry hint above.
     */
    static String failureHint(String composerText, String failedRequest,
            boolean deliberateStop) {
        String composer = normalize(composerText);
        String failed = normalize(failedRequest);
        if (composer.isEmpty() || failed.isEmpty()) return null;
        if (!composer.equals(failed))
            return deliberateStop
                ? "输入框里是你新写的草稿，不是刚才停止的偏好；直接发送会发送新草稿。"
                : "输入框里是你新写的草稿，不是刚才失败的偏好；直接发送会发送新草稿。";
        return deliberateStop
            ? "你的偏好还在输入框里，可修改后再发送。"
            : "你的偏好还在输入框里，可直接发送重试。";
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
