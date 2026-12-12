package com.example.travelguide;

import java.util.List;

/**
 * Regression for issue #64 (with #66's left icons): 「我的」 showed only
 * three counts, so no record was visible before tapping through. The
 * preview decision is pure logic: each category keeps its newest three
 * real records, loading / empty / failed are distinct states, blank
 * titles fall back honestly, and expanding one row collapses the rest.
 */
public final class ProfilePreviewHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Newest three only, order preserved, no invented rows.
        List<ProfilePreview.Row> five = List.of(
            row("1"), row("2"), row("3"), row("4"), row("5"));
        ProfilePreview.Section section = ProfilePreview.Section.of(five, false);
        check("state rows", ProfilePreview.State.ROWS, section.state);
        check("recent count", 3, section.rows.size());
        check("recent first", "1", section.rows.get(0).id);
        check("recent last", "3", section.rows.get(2).id);

        // Empty is not loading and not failure; a fresh install shows no
        // fabricated records.
        check("empty state", ProfilePreview.State.EMPTY,
            ProfilePreview.Section.of(List.of(), false).state);
        check("failed state", ProfilePreview.State.FAILED,
            ProfilePreview.Section.of(List.of(), true).state);
        check("loading state", ProfilePreview.State.LOADING,
            ProfilePreview.Section.loading().state);
        // A failed read must not present stale rows as current.
        check("failed hides rows", 0,
            ProfilePreview.Section.of(five, true).rows.size());

        // History row: real title chain, date + demo summary, snapshot detail.
        ProfilePreview.Row history = ProfilePreview.history(
            7, "西湖 · 雷峰塔", "12月3日 09:30", true, "第一天……", "慢节奏", false,
            List.of("西湖", "雷峰塔"));
        check("history id", "7", history.id);
        check("history title", "西湖 → 雷峰塔", history.title);
        if (!history.summary.contains("本地示例"))
            throw new AssertionError("demo summary: " + history.summary);
        cases++;
        if (!history.detail.contains("第一天") || !history.detail.contains("慢节奏"))
            throw new AssertionError("history detail: " + history.detail);
        cases++;

        // Issue #253: after a history route edit, the title carries the
        // current stops but the snapshot is still the original plan. The
        // expanded detail must show the current stops first and label the
        // snapshot 原始安排, never present the replaced stop as current.
        ProfilePreview.Row edited = ProfilePreview.history(
            8, "西湖 · 龙井村", "12月3日 09:30", false,
            "西湖\n建议步行 · 约 20 分钟\n灵隐寺", "慢节奏", true,
            List.of("西湖", "龙井村"));
        check("edited title", "西湖 → 龙井村", edited.title);
        if (!edited.detail.startsWith("当前站点：西湖 → 龙井村")
                || !edited.detail.contains("原始安排")
                || edited.detail.indexOf("原始安排") > edited.detail.indexOf("灵隐寺"))
            throw new AssertionError("edited detail: " + edited.detail);
        cases++;
        // Unedited history keeps the plain snapshot, unlabelled.
        ProfilePreview.Row unedited = ProfilePreview.history(
            9, "西湖 · 灵隐寺", "12月3日 09:30", false,
            "西湖\n灵隐寺", "", false,
            List.of("西湖", "灵隐寺"));
        check("unedited detail", "西湖\n灵隐寺", unedited.detail);

        // Issue #669: an imported trip keeps its custom title when a
        // stop is replaced, so the title is not the route. The
        // expanded preview must take 当前站点 from the structured
        // stops -- naming the title the current stop hid the new
        // stop entirely -- while the title itself stays as written
        // and the old snapshot stays labelled 原始安排.
        ProfilePreview.Row custom = ProfilePreview.history(
            10, "爸妈周末慢游", "12月3日 09:30", false,
            "西湖\n灵隐寺", "", true, List.of("西湖", "龙井村"));
        check("custom title kept", "爸妈周末慢游", custom.title);
        if (!custom.detail.startsWith("当前站点：西湖 → 龙井村")
                || custom.detail.contains("当前站点：爸妈周末慢游")
                || !custom.detail.contains("原始安排")
                || custom.detail.indexOf("原始安排") > custom.detail.indexOf("灵隐寺"))
            throw new AssertionError("custom detail: " + custom.detail);
        cases++;
        // Edited but no structured stops readable: never fall back
        // to presenting the title as the current stop.
        ProfilePreview.Row noStops = ProfilePreview.history(
            11, "爸妈周末慢游", "12月3日 09:30", false,
            "西湖\n灵隐寺", "", true, List.of());
        if (noStops.detail.contains("当前站点")
                || !noStops.detail.startsWith("原始安排"))
            throw new AssertionError("no-stops detail: " + noStops.detail);
        cases++;

        // Saved row: address summary wins, category stands in when blank.
        check("saved summary", "西湖区龙井路",
            ProfilePreview.saved("p1", "龙井村", "景点", "西湖区龙井路", "").summary);
        check("saved fallback", "景点",
            ProfilePreview.saved("p1", "龙井村", "景点", " ", "").summary);
        check("saved blank name", "未命名地点",
            ProfilePreview.saved("p1", " ", "景点", "", "").title);

        // Note row: untitled fallback, pin summary, body detail.
        ProfilePreview.Row note = ProfilePreview.note(
            "n1", "", "湖边风大。", "西湖", "12月3日", false);
        check("note title", "未命名游记", note.title);
        if (!note.summary.contains("西湖"))
            throw new AssertionError("note summary: " + note.summary);
        cases++;
        // Issue #262: the expanded preview must show the saved place too,
        // not only the summary line (received notes carry it as text).
        if (!note.detail.contains("西湖") || !note.detail.contains("湖边风大。"))
            throw new AssertionError("note detail place: " + note.detail);
        cases++;
        check("note empty body", "（没有正文）",
            ProfilePreview.note("n2", "题", " ", null, "12月3日", false).detail);
        if (!ProfilePreview.note("n3", "题", "文", null, "12月3日", true)
                .summary.contains("收到的游记"))
            throw new AssertionError("imported note summary");
        cases++;

        // One expanded row per section: tapping another switches, tapping
        // the open row collapses it.
        check("expand first", "a", ProfilePreview.toggle(null, "a"));
        check("expand switch", "b", ProfilePreview.toggle("a", "b"));
        check("expand collapse", null, ProfilePreview.toggle("a", "a"));

        // Expanded rows survive recreation (#261): saved ids restore
        // per kind, blanks and overflow are dropped, missing kinds
        // stay collapsed, and a stale id simply matches no row.
        String[] restored = ProfilePreview.restoreExpanded(
            new String[]{"h1", "  ", "n1", "extra"});
        check("restore length", ProfilePreview.Kind.values().length, restored.length);
        check("restore history", "h1", restored[ProfilePreview.Kind.HISTORY.ordinal()]);
        check("restore blank collapsed", null, restored[ProfilePreview.Kind.SAVED.ordinal()]);
        check("restore note", "n1", restored[ProfilePreview.Kind.NOTE.ordinal()]);
        String[] none = ProfilePreview.restoreExpanded(null);
        check("restore null length", ProfilePreview.Kind.values().length, none.length);
        check("restore null collapsed", null, none[0]);
        String[] shortSaved = ProfilePreview.restoreExpanded(new String[]{"h1"});
        check("restore short keeps first", "h1", shortSaved[0]);
        check("restore short pads null", null, shortSaved[2]);

        // Every category carries a left icon glyph and an accessible name
        // (#66), and the right side only hints expansion.
        for (ProfilePreview.Kind kind : ProfilePreview.Kind.values()) {
            if (kind.glyph.isEmpty() || kind.label.isEmpty())
                throw new AssertionError("kind icon/label: " + kind);
            cases++;
        }

        // Saved-map open (#259): a transient read failure is not a
        // removal. Only a successful read that finds no coordinate-
        // bearing entry may say the place is no longer saved; a
        // failed read asks for a retry, and a found place opens.
        check("saved map found opens", ProfilePreview.SavedMapOutcome.OPEN,
            ProfilePreview.savedMapOutcome(false, true));
        check("saved map missing removed", ProfilePreview.SavedMapOutcome.REMOVED,
            ProfilePreview.savedMapOutcome(false, false));
        check("saved map read failure distinct",
            ProfilePreview.SavedMapOutcome.READ_FAILED,
            ProfilePreview.savedMapOutcome(true, false));
        check("saved map failure wins over stale hit",
            ProfilePreview.SavedMapOutcome.READ_FAILED,
            ProfilePreview.savedMapOutcome(true, true));
        check("removed message", "这个地点已不在本机收藏中。",
            ProfilePreview.savedMapMessage(ProfilePreview.SavedMapOutcome.REMOVED));
        check("read failure message", "暂时无法读取收藏，请重试。",
            ProfilePreview.savedMapMessage(ProfilePreview.SavedMapOutcome.READ_FAILED));
        check("open has no message", null,
            ProfilePreview.savedMapMessage(ProfilePreview.SavedMapOutcome.OPEN));

        // Saved-map delivery (#354): the async read may finish after
        // the user already left 「我的」 for another tab. A paused page
        // must not launch the map over the page now in front; the
        // outcome waits until this page resumes. A finishing or
        // destroyed page drops it outright.
        check("saved map opens while resumed",
            ProfilePreview.SavedMapDelivery.DELIVER,
            ProfilePreview.savedMapDelivery(false, true));
        check("saved map defers while paused",
            ProfilePreview.SavedMapDelivery.DEFER,
            ProfilePreview.savedMapDelivery(false, false));
        check("saved map dropped when gone",
            ProfilePreview.SavedMapDelivery.DROP,
            ProfilePreview.savedMapDelivery(true, false));
        check("saved map dropped even if resumed flag stale",
            ProfilePreview.SavedMapDelivery.DROP,
            ProfilePreview.savedMapDelivery(true, true));

        System.out.println("ProfilePreviewHostTest: " + cases + " cases passed");
    }

    private static ProfilePreview.Row row(String id) {
        return ProfilePreview.note(id, "题" + id, "文", null, "12月3日", false);
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
