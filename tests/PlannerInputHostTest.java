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
        System.out.println("PlannerInputHostTest: " + assertions + " cases passed");
    }
}
