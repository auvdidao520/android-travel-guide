package com.example.travelguide.notes;

import java.util.List;

/**
 * Regression for issue #477: a note whose title was only full-width
 * spaces (U+3000, from a Chinese IME) with no body and no photo saved
 * as a blank card -- trim() does not remove U+3000, so it counted as
 * content, and the list never fell back to 「未命名笔记」. The same
 * content passed travel-note import validation. Full-width spaces
 * must count as blank exactly like half-width spaces, while real
 * text or a photo still saves.
 */
public final class NoteRulesHostTest {
    private static int cases;
    private static final String IDEOGRAPHIC = "\u3000\u3000";

    public static void main(String[] args) {
        // The reported case: full-width-only title, no body, no photo.
        check(!NoteRules.accepts(IDEOGRAPHIC, "", 0),
            "full-width-only title with nothing else is rejected");
        check(!NoteRules.accepts("", IDEOGRAPHIC, 0),
            "full-width-only body with nothing else is rejected");
        check(!NoteRules.accepts(IDEOGRAPHIC, " \t" + IDEOGRAPHIC, 0),
            "mixed half/full-width blank is rejected");
        cases++;

        // Half-width blank was already rejected; keep it that way.
        check(!NoteRules.accepts("  ", "", 0), "half-width blank still rejected");
        check(!NoteRules.accepts("", "", 0), "empty note still rejected");
        cases++;

        // Real content still saves, including text padded with
        // full-width spaces, and a photo alone still counts.
        check(NoteRules.accepts(IDEOGRAPHIC + "西湖" + IDEOGRAPHIC, "", 0),
            "real title padded with full-width spaces saves");
        check(NoteRules.accepts(IDEOGRAPHIC, "正文", 0),
            "blank title with real body saves");
        check(NoteRules.accepts(IDEOGRAPHIC, "", 1),
            "blank title with a photo saves");
        cases++;

        // Blank detection shared by the untitled fallback: a legacy
        // full-width-only title must read as blank so the list shows
        // 「未命名笔记」 instead of an invisible title.
        check(NoteRules.blank(IDEOGRAPHIC), "full-width-only title is blank");
        check(NoteRules.blank("  "), "half-width title is blank");
        check(NoteRules.blank(""), "empty title is blank");
        check(!NoteRules.blank(IDEOGRAPHIC + "西湖"), "real title is not blank");
        cases++;

        // Stored text drops full-width padding like half-width padding.
        check("西湖".equals(NoteRules.cleaned(IDEOGRAPHIC + "西湖" + IDEOGRAPHIC)),
            "cleaned title drops full-width padding");
        check("".equals(NoteRules.cleaned(IDEOGRAPHIC)),
            "cleaned blank title is empty");
        cases++;

        // Issue #603: confirming a save that already landed (the
        // restored pending save replays the same id and content)
        // must be recognised as unchanged, so the store can leave
        // updated_at -- the card date and recent order -- alone.
        // Any real difference is an edit and must still update.
        check(NoteRules.unchanged("西湖", "正文", "pin-1", "西湖", List.of("a", "b"),
                "西湖", "正文", "pin-1", "西湖", List.of("a", "b")),
            "identical replay is unchanged");
        check(NoteRules.unchanged("西湖", "正文", null, null, List.of(),
                " 西湖 ", "正文" + IDEOGRAPHIC, null, null, List.of()),
            "padding-only difference is unchanged (stored form)");
        check(!NoteRules.unchanged("西湖", "正文", null, null, List.of(),
                "灵隐寺", "正文", null, null, List.of()),
            "title edit is a change");
        check(!NoteRules.unchanged("西湖", "正文", null, null, List.of(),
                "西湖", "新正文", null, null, List.of()),
            "body edit is a change");
        check(!NoteRules.unchanged("西湖", "正文", "pin-1", "西湖", List.of(),
                "西湖", "正文", "pin-2", "灵隐寺", List.of()),
            "place edit is a change");
        check(!NoteRules.unchanged("西湖", "正文", null, null, List.of(),
                "西湖", "正文", "pin-1", "西湖", List.of()),
            "adding a place is a change");
        check(!NoteRules.unchanged("西湖", "正文", null, null, List.of("a", "b"),
                "西湖", "正文", null, null, List.of("b", "a")),
            "photo reorder is a change");
        check(!NoteRules.unchanged("西湖", "正文", null, null, List.of("a"),
                "西湖", "正文", null, null, List.of("a", "b")),
            "photo added is a change");
        cases++;

        System.out.println("NoteRulesHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
