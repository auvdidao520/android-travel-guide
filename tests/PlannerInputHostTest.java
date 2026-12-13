package com.example.travelguide.itinerary;

/**
 * Regression check for issue #575: full-width spaces (U+3000) alone
 * survived String.trim(), cleared the previous draft in begin(), and
 * were only rejected by the backend as a blank goal. The composer
 * normalisation must treat every Unicode whitespace the backend's
 * trim would strip as blank, while real text (Chinese included)
 * passes with only its surrounding whitespace removed.
 */
final class PlannerInputHostTest {
    private static int assertions;

    private static void check(String raw, String expected, String label) {
        assertions++;
        String actual = PlannerInput.normalize(raw);
        if (!expected.equals(actual))
            throw new AssertionError(label + ": expected <" + expected
                + "> but was <" + actual + ">");
    }

    private static void checkLine(String raw, String expected, String label) {
        assertions++;
        String actual = PlannerInput.legacySingleLine(raw);
        if (!expected.equals(actual))
            throw new AssertionError(label + ": expected <" + expected
                + "> but was <" + actual + ">");
    }

    private static void checkHint(String composer, String failed,
            String expected, String label) {
        assertions++;
        String actual = PlannerInput.failureHint(composer, failed);
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected <" + expected
                + "> but was <" + actual + ">");
    }

    private static void checkHint(String composer, String failed,
            boolean deliberateStop, String expected, String label) {
        assertions++;
        String actual = PlannerInput.failureHint(composer, failed, deliberateStop);
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected <" + expected
                + "> but was <" + actual + ">");
    }

    public static void main(String[] args) {
        check("", "", "empty");
        check("  ", "", "half-width spaces");
        check("\u3000\u3000", "", "full-width spaces (#575)");
        check("\u00A0\u2003\u202F", "", "no-break and em spaces");
        check("\t\r\n\u000B\f", "", "ASCII whitespace");
        check("\uFEFF", "", "byte-order mark the backend trims");
        check(null, "", "null");
        check("\u3000想去西湖\u3000", "想去西湖", "Chinese goal kept");
        check("  slow morning  ", "slow morning", "surrounding spaces");
        check("西湖\u3000灵隐", "西湖\u3000灵隐", "inner space kept");
        checkLine("下午出发\n少走路", "下午出发 少走路", "LF becomes space (#709)");
        checkLine("下午出发\r\n少走路", "下午出发 少走路", "CRLF is one space (#709)");
        checkLine("下午出发\r少走路", "下午出发 少走路", "CR becomes space (#709)");
        checkLine("a\n\nb", "a  b", "each newline kept as a space");
        checkLine("想去西湖", "想去西湖", "no newline unchanged");
        checkLine("西湖\u3000灵隐", "西湖\u3000灵隐", "inner full-width space kept");
        // #757: a newer draft typed while waiting is not the failed
        // preference, and the hint must say so instead of pointing at
        // the composer as the retry text.
        checkHint("下午改为打车", "上午只走步行路线",
            "输入框里是你新写的草稿，不是刚才失败的偏好；直接发送会发送新草稿。",
            "new draft is not the failed preference (#757)");
        checkHint("上午只走步行路线", "上午只走步行路线",
            "你的偏好还在输入框里，可直接发送重试。",
            "restored preference is the retry text (#757)");
        checkHint("  上午只走步行路线\u3000", "上午只走步行路线",
            "你的偏好还在输入框里，可直接发送重试。",
            "same preference with surrounding blanks still retries (#757)");
        checkHint("", "上午只走步行路线", null,
            "empty composer makes no claim (#757)");
        checkHint("\u3000 ", "上午只走步行路线", null,
            "blank-only composer makes no claim (#757)");
        checkHint("下午改为打车", null, null,
            "no failed request makes no claim (#757)");
        // #853: a deliberately stopped/cancelled plan keeps its
        // editable preference but must not be nudged to retry.
        checkHint("上午只走步行路线", "上午只走步行路线", true,
            "你的偏好还在输入框里，可修改后再发送。",
            "stopped plan gets no retry nudge (#853)");
        checkHint("下午改为打车", "上午只走步行路线", true,
            "输入框里是你新写的草稿，不是刚才停止的偏好；直接发送会发送新草稿。",
            "new draft after stop is still named new (#853)");
        checkHint("上午只走步行路线", "上午只走步行路线", false,
            "你的偏好还在输入框里，可直接发送重试。",
            "ordinary failure keeps retry hint (#853)");
        checkHint("", "上午只走步行路线", true, null,
            "empty composer after stop makes no claim (#853)");
        System.out.println("PlannerInputHostTest: " + assertions + " cases passed");
    }
}
