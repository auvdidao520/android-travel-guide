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
        // Issue #462: same-name branches whose long addresses share a
        // prefix and differ only at the tail (door number) must not
        // truncate into identical labels.
        String prefix = "浙江省杭州市西湖区文三路".repeat(12);
        String north = PinLabels.candidate("西湖茶馆", prefix + "北门101号",
            30.25, 120.14, true);
        String south = PinLabels.candidate("西湖茶馆", prefix + "南门102号",
            30.26, 120.15, true);
        check(valid(north) && valid(south)
            && north.length() <= 120 && south.length() <= 120,
            "issue 462: long-address labels stay valid and capped");
        check(!north.equals(south),
            "issue 462: tail-differing addresses stay distinguishable");
        check(north.contains("北门101") && south.contains("南门102"),
            "issue 462: distinguishing address tail survives truncation");
        // Issue #663: the travel map's pin drawer showed two
        // same-name custom markers as identical rows; the note that
        // tells them apart only appeared after tapping one (which
        // jumps to its coordinates). Duplicate names must carry
        // their differing note/address before the tap, coordinates
        // when neither distinguishes them; a unique name stays plain.
        var drawer = PinLabels.drawer(java.util.List.of(
            new PinLabels.Row("入口", "西门", "", 30.25, 120.11, false),
            new PinLabels.Row("入口", "东门", "", 30.26, 120.18, false),
            new PinLabels.Row("博物馆", "周一闭馆", "", 30.27, 120.19, false)));
        check(drawer.equals(java.util.List.of(
                "入口 · 西门", "入口 · 东门", "博物馆")),
            "issue 663: same-name drawer rows carry their notes, "
                + "unique name stays plain, got " + drawer);
        // Same name and same note: coordinates are what differ.
        var sameNote = PinLabels.drawer(java.util.List.of(
            new PinLabels.Row("入口", "集合点", "", 30.25, 120.11, false),
            new PinLabels.Row("入口", "集合点", "", 30.26, 120.18, false)));
        check(!sameNote.get(0).equals(sameNote.get(1))
                && sameNote.get(0).contains("120.11000")
                && sameNote.get(1).contains("120.18000"),
            "issue 663: same name and note fall back to coordinates, got "
                + sameNote);
        // No note: the saved address distinguishes, else coordinates.
        var byAddress = PinLabels.drawer(java.util.List.of(
            new PinLabels.Row("茶馆", "", "湖滨路1号", 30.25, 120.11, false),
            new PinLabels.Row("茶馆", "", "南山路2号", 30.26, 120.18, false),
            new PinLabels.Row("茶馆", "", "", 30.27, 120.19, false)));
        check(byAddress.get(0).equals("茶馆 · 湖滨路1号")
                && byAddress.get(1).equals("茶馆 · 南山路2号")
                && byAddress.get(2).contains("120.19000"),
            "issue 663: address, then coordinates, distinguish rows, got "
                + byAddress);
        // Demo suffix is part of the shown name; a multi-line note
        // collapses to one row line.
        var demo = PinLabels.drawer(java.util.List.of(
            new PinLabels.Row("入口", "西门\n集合", "", 30.25, 120.11, true),
            new PinLabels.Row("入口", "东门", "", 30.26, 120.18, true),
            new PinLabels.Row("西湖", "", "", 30.27, 120.19, true)));
        check(demo.equals(java.util.List.of(
                "入口（示例） · 西门 集合", "入口（示例） · 东门", "西湖（示例）")),
            "issue 663: demo rows keep suffix and one-line note, got " + demo);
        // Issue #816: planner candidates carried only the address,
        // so two same-name custom markers (note in description,
        // address empty) rendered as identical picker rows for
        // different IDs/coordinates. The aligned display detail
        // must carry the local note (plus coordinates, so even a
        // shared note differs); a network place keeps its address
        // and its description never becomes the label.
        String east = PinLabels.plannerDetail(true, "东门", "", 30.25, 120.11);
        String west = PinLabels.plannerDetail(true, "西门", "", 30.26, 120.18);
        check(east.contains("东门") && west.contains("西门") && !east.equals(west),
            "issue 816: same-name markers carry their notes, got "
                + east + " / " + west);
        String sameNoteA = PinLabels.plannerDetail(true, "集合点", "", 30.25, 120.11);
        String sameNoteB = PinLabels.plannerDetail(true, "集合点", "", 30.26, 120.18);
        check(!sameNoteA.equals(sameNoteB),
            "issue 816: same note still differs by coordinates");
        check(PinLabels.plannerDetail(true, "", "", 30.25, 120.11)
                .contains("120.11000"),
            "issue 816: noteless marker falls back to coordinates");
        check("湖滨路1号".equals(PinLabels.plannerDetail(
                false, "简介不应成为标签", "湖滨路1号", 30.25, 120.11)),
            "issue 816: network place keeps address, not description");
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
