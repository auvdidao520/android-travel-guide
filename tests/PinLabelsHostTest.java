package com.example.travelguide.places;

/**
 * Issue #359: a duplicate-name candidate whose long address forces
 * the name to be truncated must keep whole characters. Truncating by
 * UTF-16 code units could keep only the high surrogate of an emoji,
 * leaving an illegal half-character mid-label; pin validation then
 * rejected the label and the valid place vanished from the chooser.
 */
final class PinLabelsHostTest {
    private static int assertions;

    public static void main(String[] args) {
        // keep = 120 - (3 + 114) = 3 code units: 西 湖 + half of 😀.
        String name = "西湖😀" + "湖".repeat(200);
        String address = "路".repeat(114);
        String label = PinLabels.candidate(name, address, 30.25, 120.14, true);
        check(label != null && valid(label) && label.length() <= 120,
            "issue 359: duplicate label keeps whole characters, got length "
                + (label == null ? -1 : label.length()));
        check(label.startsWith("西湖 · "), "issue 359: truncated name keeps its whole prefix");
        check(label.endsWith(address), "issue 359: distinguishing address survives");

        // The same place without a duplicate stays selectable.
        String unique = PinLabels.candidate(name, address, 30.25, 120.14, false);
        check(valid(unique) && unique.length() <= 120, "unique long name truncated whole");

        // Emoji exactly at the plain pin cap.
        String capped = PinLabels.pin("湖".repeat(119) + "😀" + "湖".repeat(10));
        check(valid(capped) && capped.length() == 119, "pin cap drops a split emoji whole");

        // Ordinary duplicate still carries its address (#264).
        check("西湖 · 湖滨路".equals(
            PinLabels.candidate("西湖", "湖滨路", 30.25, 120.14, true)),
            "duplicate name carries address");
        // No address: coordinates distinguish the branches.
        check("西湖 · 30.25000, 120.14000".equals(
            PinLabels.candidate("西湖", "", 30.25, 120.14, true)),
            "duplicate without address carries coordinates");
        // An over-long address alone still yields a valid capped label.
        String longAddress = PinLabels.candidate("西湖😀" + "湖".repeat(50),
            "路".repeat(200) + "😀", 30.25, 120.14, true);
        check(valid(longAddress) && longAddress.length() <= 120 && !longAddress.isEmpty(),
            "over-long address capped to a valid label");
        check(PinLabels.pin(null) == null, "null name stays null");
        System.out.println("PinLabelsHostTest: " + assertions + " assertions passed");
    }

    /** Mirrors NoteRules.validText: no unpaired surrogates. */
    private static boolean valid(String value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i))) return false;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
