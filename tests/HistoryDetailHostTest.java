package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Regression for issue #46: old text history records opened in an
 * AlertDialog, truncating long snapshots with no reading hierarchy.
 * The detail-page decision is pure: title chain, caption, full body
 * (never truncated), preferences section only when present, stop chain
 * for route trips, and which actions the page offers.
 */
public final class HistoryDetailHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Legacy text record: full snapshot kept, no route actions.
        String longBody = "第一天去西湖。".repeat(200);
        HistoryDetail legacy = HistoryDetail.of(
            "西湖 · 雷峰塔", "12月3日 09:30", true, longBody, "慢节奏", List.of(), false);
        // No structured stops: the stored title is shown as written
        // (#240), never rewritten by guessing where its separators are.
        check("legacy title verbatim", "西湖 · 雷峰塔", legacy.title);
        if (!legacy.caption.contains("本地示例"))
            throw new AssertionError("caption: " + legacy.caption);
        cases++;
        check("body untruncated", longBody, legacy.body);
        check("preferences shown", true, legacy.showPreferences);
        check("no map action", false, legacy.showMapAction);
        check("no days action", false, legacy.showDaysAction);

        // Empty snapshot/preferences are stated, not hidden or invented.
        HistoryDetail empty = HistoryDetail.of(
            "旧行程", "1月1日 08:00", false, "  ", "", List.of(), false);
        check("empty body stated", "（这份行程没有保存正文。）", empty.body);
        check("preferences hidden", false, empty.showPreferences);

        // Route trip: stop chain plus map/days actions; a day-scheduled
        // trip labels the map entry read-only.
        HistoryDetail route = HistoryDetail.of(
            "西湖 · 灵隐寺", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺"), false);
        check("map action", true, route.showMapAction);
        check("days action", true, route.showDaysAction);
        check("map label", "地图行程", route.mapActionLabel);
        if (!route.stopChain.contains("西湖") || !route.stopChain.contains("灵隐寺"))
            throw new AssertionError("stop chain: " + route.stopChain);
        cases++;
        HistoryDetail scheduled = HistoryDetail.of(
            "西湖 · 灵隐寺", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺"), true);
        check("readonly label", "地图行程（只读）", scheduled.mapActionLabel);

        // #225: the day-schedule lookup failed while the history list
        // itself read fine. The trip stays listed and its schedule state
        // is labelled unknown — never presented as unscheduled/editable.
        HistoryDetail unknown = HistoryDetail.of(
            "西湖 · 灵隐寺", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺"), null);
        check("unknown map label", "地图行程（分天状态未知）", unknown.mapActionLabel);
        if (!unknown.caption.contains("分天状态暂时无法读取"))
            throw new AssertionError("unknown caption: " + unknown.caption);
        cases++;
        check("unknown keeps actions", true, unknown.showMapAction && unknown.showDaysAction);
        // Issue #240: a stop name may itself contain the separator.
        // Two stops, one named with an interpunct, must render one arrow
        // between the stops -- not a phantom third stop -- on both the
        // detail title and the history list headline.
        HistoryDetail dotted = HistoryDetail.of(
            "西湖 · 湖滨码头 · 龙井村", "12月3日 09:30", false, "正文", "",
            List.of("西湖 · 湖滨码头", "龙井村"), false);
        // Issue #368 supersedes the title half of #240: the stored
        // title is the headline verbatim (it may be a custom name),
        // and the stop order is the separate route summary, arrows
        // between structured stops only.
        check("dotted stop title verbatim", "西湖 · 湖滨码头 · 龙井村", dotted.title);
        check("dotted stop chain", "西湖 · 湖滨码头 → 龙井村", dotted.stopChain);
        check("headline is stored title", "西湖 · 湖滨码头 · 龙井村",
            HistoryDetail.headline("西湖 · 湖滨码头 · 龙井村",
                List.of("西湖 · 湖滨码头", "龙井村")));
        check("route summary from stops", "西湖 · 湖滨码头 → 龙井村",
            HistoryDetail.routeSummary("西湖 · 湖滨码头 · 龙井村",
                List.of("西湖 · 湖滨码头", "龙井村")));
        // Imported custom title with coordinate stops (#368): the
        // name survives in list and detail; stops summarise below.
        HistoryDetail imported = HistoryDetail.of(
            "期末散心：杭州西湖线", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺", "龙井村"), false);
        check("custom title kept", "期末散心：杭州西湖线", imported.title);
        check("custom title chain", "西湖 → 灵隐寺 → 龙井村", imported.stopChain);
        check("custom headline kept", "期末散心：杭州西湖线",
            HistoryDetail.headline("期末散心：杭州西湖线",
                List.of("西湖", "灵隐寺", "龙井村")));
        check("custom route summary", "西湖 → 灵隐寺 → 龙井村",
            HistoryDetail.routeSummary("期末散心：杭州西湖线",
                List.of("西湖", "灵隐寺", "龙井村")));
        // No stored title: the stop chain itself is the headline and
        // is not repeated as its own summary; actions still show.
        HistoryDetail untitled = HistoryDetail.of(
            " ", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺"), false);
        check("untitled headline is chain", "西湖 → 灵隐寺", untitled.title);
        check("untitled chain not repeated", "", untitled.stopChain);
        check("untitled keeps map action", true, untitled.showMapAction);
        check("untitled summary empty", "",
            HistoryDetail.routeSummary(" ", List.of("西湖", "灵隐寺")));
        check("headline without stops verbatim", "西湖 · 湖滨码头 · 龙井村",
            HistoryDetail.headline("西湖 · 湖滨码头 · 龙井村", List.of()));
        check("headline blank title", "未命名行程",
            HistoryDetail.headline(" ", null));

        // Issue #549: after a history route edit the title/stop chain
        // follow the new stops but the snapshot is still the original
        // arrangement; the detail body must say so instead of listing
        // the replaced stop and its old duration unlabelled.
        HistoryDetail edited = HistoryDetail.of(
            "西湖 · 龙井村", "12月3日 09:30", false,
            "西湖\n建议打车 · 约 17 分钟\n灵隐寺", "",
            List.of("西湖", "龙井村"), false, true);
        check("edited chain current", "西湖 → 龙井村", edited.stopChain);
        if (!edited.body.startsWith("原始安排（不随手动编辑更新）："))
            throw new AssertionError("edited body label: " + edited.body);
        cases++;
        if (!edited.body.contains("灵隐寺") || !edited.body.contains("17 分钟"))
            throw new AssertionError("original body kept: " + edited.body);
        cases++;
        HistoryDetail unedited = HistoryDetail.of(
            "西湖 · 灵隐寺", "12月3日 09:30", false,
            "西湖\n建议打车 · 约 17 分钟\n灵隐寺", "",
            List.of("西湖", "灵隐寺"), false, false);
        check("unedited body unlabelled",
            "西湖\n建议打车 · 约 17 分钟\n灵隐寺", unedited.body);
        HistoryDetail editedEmpty = HistoryDetail.of(
            "西湖 · 龙井村", "12月3日 09:30", false, "  ", "",
            List.of("西湖", "龙井村"), false, true);
        check("edited empty body stated", "（这份行程没有保存正文。）",
            editedEmpty.body);

        // Issue #687: with a saved day layout the detail stop chain
        // must follow the schedule, not the original route order:
        // 灵隐寺 moved to day 2 must not sit between day 1's 西湖
        // and 龙井村. The stored title and snapshot stay untouched;
        // an untitled trip's headline follows schedule order too,
        // and a scheduled trip whose layout cannot be read labels
        // its chain as the original order instead of implying it
        // is the current arrangement.
        HistoryDetail grouped = HistoryDetail.of(
            "杭州三站", "12月3日 09:30", false, "原始正文", "",
            List.of("西湖", "灵隐寺", "龙井村"), true, false,
            List.of("第 1 天", "第 2 天"),
            List.of(List.of("西湖", "龙井村"), List.of("灵隐寺")));
        check("grouped chain by day",
            "第 1 天：西湖 → 龙井村\n第 2 天：灵隐寺", grouped.stopChain);
        check("grouped title kept", "杭州三站", grouped.title);
        // Issue #702: the snapshot still describes the pre-layout
        // walk (西湖之后步行去灵隐寺，再去龙井村) while the chain
        // above groups by day; the body must be labelled as the
        // original arrangement, not presented as the current
        // plan. The original text itself is kept verbatim.
        check("grouped body labelled original",
            "原始安排（分天调整前的计划，以上方分天分组为准）：\n原始正文",
            grouped.body);
        HistoryDetail groupedUntitled = HistoryDetail.of(
            " ", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺", "龙井村"), true, false,
            List.of("第 1 天", "第 2 天"),
            List.of(List.of("西湖", "龙井村"), List.of("灵隐寺")));
        check("grouped untitled headline schedule order",
            "西湖 → 龙井村 → 灵隐寺", groupedUntitled.title);
        check("grouped untitled chain shown",
            "第 1 天：西湖 → 龙井村\n第 2 天：灵隐寺",
            groupedUntitled.stopChain);
        HistoryDetail groupedEmptyDay = HistoryDetail.of(
            "杭州三站", "12月3日 09:30", false, "正文", "",
            List.of("西湖"), true, false,
            List.of("第 1 天", "第 2 天"),
            List.of(List.of("西湖"), List.of()));
        check("grouped empty day stated",
            "第 1 天：西湖\n第 2 天：（无站点）", groupedEmptyDay.stopChain);
        HistoryDetail scheduledNoLayout = HistoryDetail.of(
            "杭州三站", "12月3日 09:30", false, "正文", "",
            List.of("西湖", "灵隐寺", "龙井村"), true, false,
            List.of(), List.of());
        check("scheduled unreadable chain original",
            "西湖 → 灵隐寺 → 龙井村", scheduledNoLayout.stopChain);
        if (!scheduledNoLayout.caption.contains("站点为原始顺序"))
            throw new AssertionError(
                "scheduled unreadable caption: " + scheduledNoLayout.caption);
        cases++;
        // No layout was applied there, so chain and body agree on
        // the original order and the body needs no label (#702).
        check("scheduled unreadable body unlabelled", "正文",
            scheduledNoLayout.body);
        // Edited and grouped at once: one label covers both, and
        // an empty snapshot still just states that (#702).
        HistoryDetail groupedEdited = HistoryDetail.of(
            "杭州三站", "12月3日 09:30", false,
            "09:00 西湖，之后步行去灵隐寺", "",
            List.of("西湖", "龙井村", "灵隐寺"), true, true,
            List.of("第 1 天", "第 2 天"),
            List.of(List.of("西湖", "龙井村"), List.of("灵隐寺")));
        check("grouped edited body labelled once",
            "原始安排（不随手动编辑与分天调整更新，以上方分天分组为准）："
                + "\n09:00 西湖，之后步行去灵隐寺",
            groupedEdited.body);
        HistoryDetail groupedEmpty = HistoryDetail.of(
            "杭州三站", "12月3日 09:30", false, "  ", "",
            List.of("西湖", "灵隐寺"), true, false,
            List.of("第 1 天", "第 2 天"),
            List.of(List.of("西湖"), List.of("灵隐寺")));
        check("grouped empty body stated", "（这份行程没有保存正文。）",
            groupedEmpty.body);

        // Issue #710: the history list card summarised stops in the
        // original route order while its straight-line total already
        // followed the saved day layout (#463), so one card described
        // two different routes. The card summary must group by the
        // same layout; an unreadable layout labels the original
        // order instead of implying it is the current arrangement.
        check("card summary grouped by day",
            "第 1 天：西湖 → 龙井村\n第 2 天：灵隐寺",
            HistoryDetail.cardSummary("杭州三站",
                List.of("西湖", "灵隐寺", "龙井村"),
                true,
                List.of("第 1 天", "第 2 天"),
                List.of(List.of("西湖", "龙井村"),
                    List.of("灵隐寺"))));
        check("card headline schedule order when untitled",
            "西湖 → 龙井村 → 灵隐寺",
            HistoryDetail.cardHeadline(" ",
                List.of("西湖", "灵隐寺", "龙井村"),
                List.of("第 1 天", "第 2 天"),
                List.of(List.of("西湖", "龙井村"),
                    List.of("灵隐寺"))));
        check("card headline stored title kept",
            "杭州三站",
            HistoryDetail.cardHeadline("杭州三站",
                List.of("西湖", "灵隐寺"),
                List.of("第 1 天"),
                List.of(List.of("西湖", "灵隐寺"))));
        check("card summary scheduled unreadable labelled original",
            "原始顺序：西湖 → 灵隐寺"
                + " → 龙井村",
            HistoryDetail.cardSummary("杭州三站",
                List.of("西湖", "灵隐寺", "龙井村"),
                true, List.of(), List.of()));
        check("card summary unknown labelled original",
            "原始顺序（分天状态未知）："
                + "西湖 → 灵隐寺",
            HistoryDetail.cardSummary("杭州三站",
                List.of("西湖", "灵隐寺"),
                null, List.of(), List.of()));
        check("card summary untitled unreadable label only",
            "站点为原始顺序",
            HistoryDetail.cardSummary(" ",
                List.of("西湖", "灵隐寺"),
                true, List.of(), List.of()));
        check("card summary unscheduled plain chain",
            "西湖 → 灵隐寺",
            HistoryDetail.cardSummary("杭州三站",
                List.of("西湖", "灵隐寺"),
                false, List.of(), List.of()));
        check("card summary grouped empty day stated",
            "第 1 天：西湖\n第 2 天：（无站点）",
            HistoryDetail.cardSummary("杭州三站",
                List.of("西湖"), true,
                List.of("第 1 天", "第 2 天"),
                List.of(List.of("西湖"), List.of())));

        // Issue #324: a finished load must not keep saying it is still
        // loading. Failure and missing are distinct terminal states;
        // only the temporary failure offers an in-page retry.
        check("loading message", "正在读取这份行程…",
            HistoryDetail.LoadState.LOADING.message());
        check("loading not retryable", false,
            HistoryDetail.LoadState.LOADING.retryable());
        check("failure message", "这份行程暂时读取失败。",
            HistoryDetail.LoadState.FAILED.message());
        check("failure retryable", true,
            HistoryDetail.LoadState.FAILED.retryable());
        check("missing message", "这份行程已不在本机记录中。",
            HistoryDetail.LoadState.MISSING.message());
        check("missing not retryable", false,
            HistoryDetail.LoadState.MISSING.retryable());

        // Blank title falls back honestly.
        check("blank title", "未命名行程", HistoryDetail.of(
            " ", "1月1日", false, "文", "", null, false).title);

        // Issue #405: a detail page that already read fine must not
        // lose its content when a later refresh hits a temporary
        // store failure. First-load failure still errors with retry,
        // a confirmed missing record clears the page, and a
        // successful re-read always shows the latest data.
        check("refresh failure keeps last", HistoryDetail.Refresh.STALE,
            HistoryDetail.refresh(true, false, true));
        check("first failure errors", HistoryDetail.Refresh.FAILED,
            HistoryDetail.refresh(false, false, true));
        check("confirmed missing clears", HistoryDetail.Refresh.MISSING,
            HistoryDetail.refresh(true, false, false));
        check("missing without last", HistoryDetail.Refresh.MISSING,
            HistoryDetail.refresh(false, false, false));
        check("fresh read wins", HistoryDetail.Refresh.FRESH,
            HistoryDetail.refresh(true, true, false));
        check("first read fresh", HistoryDetail.Refresh.FRESH,
            HistoryDetail.refresh(false, true, false));

        // Issue #671: same month/day/time in different years must
        // not render identically in list/preview labels. Outside
        // the current year the pattern carries the year; inside it
        // the caller's shorter pattern stands.
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(2026, java.util.Calendar.DECEMBER, 12, 9, 0, 0);
        long now2026 = cal.getTimeInMillis();
        cal.set(2025, java.util.Calendar.DECEMBER, 12, 9, 0, 0);
        long trip2025 = cal.getTimeInMillis();
        cal.set(2024, java.util.Calendar.DECEMBER, 12, 9, 0, 0);
        long trip2024 = cal.getTimeInMillis();
        check("same year keeps short pattern", "HH:mm",
            HistoryDetail.datePattern(now2026, now2026, "HH:mm"));
        check("last year carries year", "yyyy年M月d日 HH:mm",
            HistoryDetail.datePattern(trip2025, now2026, "HH:mm"));
        check("older year carries year", "yyyy年M月d日 HH:mm",
            HistoryDetail.datePattern(trip2024, now2026, "M月d日 HH:mm"));
        check("same year preview pattern kept", "M月d日 HH:mm",
            HistoryDetail.datePattern(now2026, now2026, "M月d日 HH:mm"));
        // The two trips from the issue now format differently.
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
            HistoryDetail.datePattern(trip2025, now2026, "M月d日 HH:mm"));
        String label2025 = fmt.format(new java.util.Date(trip2025));
        fmt.applyPattern(
            HistoryDetail.datePattern(now2026, now2026, "M月d日 HH:mm"));
        String label2026 = fmt.format(new java.util.Date(now2026));
        check("cross-year labels differ", true, !label2025.equals(label2026));
        check("last year label names year", true, label2025.startsWith("2025年"));

        System.out.println("HistoryDetailHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (!expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
