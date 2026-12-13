package com.example.travelguide.itinerary;

import java.util.Calendar;
import java.util.List;

/**
 * Reading decision for the history detail page (issue #46), kept pure
 * so it is host-testable. Old text records and new route trips share
 * one page: full body never truncated, empty content stated honestly,
 * preferences only when saved, route actions only for route trips.
 */
public final class HistoryDetail {
    /**
     * Terminal states of reading one device trip by id (#324). A load
     * that finished without a record is never still "loading": a
     * temporary store failure is retryable in place, a record that is
     * no longer there is stated as missing.
     */
    public enum LoadState {
        LOADING("正在读取这份行程…", false),
        FAILED("这份行程暂时读取失败。", true),
        MISSING("这份行程已不在本机记录中。", false);

        private final String message;
        private final boolean retryable;

        LoadState(String message, boolean retryable) {
            this.message = message;
            this.retryable = retryable;
        }

        public String message() { return message; }
        public boolean retryable() { return retryable; }
    }

    /** What a finished (re-)read of one device trip should show (#405). */
    public enum Refresh {
        /** Show the freshly read record. */
        FRESH,
        /** Refresh failed: keep the last readable record, marked stale. */
        STALE,
        /** First read failed with nothing to show: error with retry. */
        FAILED,
        /** The record is confirmed gone: clear the page. */
        MISSING
    }

    /**
     * Decide from the read outcome. A temporary failure must not erase
     * a detail page that already read fine once; only a confirmed
     * missing record clears it, and a successful re-read always wins.
     */
    public static Refresh refresh(boolean hasLast, boolean found, boolean failed) {
        if (found) return Refresh.FRESH;
        if (failed) return hasLast ? Refresh.STALE : Refresh.FAILED;
        return Refresh.MISSING;
    }

    public final String title;
    public final String caption;
    public final String body;
    public final boolean showPreferences;
    public final String preferences;
    public final String stopChain;
    public final boolean showMapAction;
    public final boolean showDaysAction;
    public final String mapActionLabel;

    private HistoryDetail(String title, String caption, String body,
                          String preferences, String stopChain,
                          boolean hasStops, Boolean scheduled) {
        this.title = title;
        this.caption = caption;
        this.body = body;
        this.preferences = preferences;
        this.showPreferences = !preferences.isEmpty();
        this.stopChain = stopChain;
        // Actions follow the structured stops themselves, not the
        // summary line: an untitled trip's headline already is the
        // chain, so its summary is empty but its actions remain.
        this.showMapAction = hasStops;
        this.showDaysAction = showMapAction;
        // Null means the schedule lookup failed (#225): label it unknown
        // instead of presenting the trip as unscheduled and editable.
        this.mapActionLabel = scheduled == null ? "地图行程（分天状态未知）"
            : scheduled ? "地图行程（只读）" : "地图行程";
    }

    /**
     * History headline for one trip (#368). The stored title is the
     * headline exactly as written -- an imported trip's custom name
     * ("期末散心：杭州西湖线") must not be replaced by its stop chain,
     * and guessing a title's separators rewrites real names (#240).
     * Only a trip with no stored title falls back to its stop chain,
     * then to an honest unnamed label.
     */
    public static String headline(String title, List<String> stopNames) {
        if (title != null && !title.trim().isEmpty()) return title.trim();
        if (stopNames != null && !stopNames.isEmpty())
            return String.join(" → ", stopNames);
        return "未命名行程";
    }

    /**
     * Route summary under the headline: the stop order with arrows
     * between structured stops only, so a stop name containing the
     * separator ("西湖 · 湖滨码头") keeps its punctuation and no
     * phantom stop appears (#240). Empty when there are no stops or
     * the headline already is the chain (untitled trip).
     */
    public static String routeSummary(String title, List<String> stopNames) {
        if (stopNames == null || stopNames.isEmpty()) return "";
        String chain = String.join(" → ", stopNames);
        return chain.equals(headline(title, stopNames)) ? "" : chain;
    }

    private static boolean grouped(List<String> dayLabels,
                                   List<List<String>> dayStopNames) {
        return dayLabels != null && dayStopNames != null
            && !dayLabels.isEmpty()
            && dayLabels.size() == dayStopNames.size();
    }

    private static List<String> scheduleOrder(List<List<String>> dayStopNames) {
        List<String> order = new java.util.ArrayList<>();
        for (List<String> day : dayStopNames)
            if (day != null) order.addAll(day);
        return order;
    }

    private static String groupedChain(List<String> dayLabels,
                                       List<List<String>> dayStopNames) {
        StringBuilder chain = new StringBuilder();
        for (int i = 0; i < dayLabels.size(); i++) {
            if (i > 0) chain.append('\n');
            List<String> day = dayStopNames.get(i);
            chain.append(dayLabels.get(i)).append('：')
                .append(day == null || day.isEmpty()
                    ? "（无站点）" : String.join(" → ", day));
        }
        return chain.toString();
    }

    /**
     * History list card headline (#710): the stored title, or for an
     * untitled trip the stop chain in saved schedule order when a
     * day layout was read -- the same layout the card's distance
     * total below it sums (#463). Without a layout the original
     * chain stands and {@link #cardSummary} labels it as such.
     */
    public static String cardHeadline(String title, List<String> stopNames,
                                      List<String> dayLabels,
                                      List<List<String>> dayStopNames) {
        return headline(title, grouped(dayLabels, dayStopNames)
            ? scheduleOrder(dayStopNames) : stopNames);
    }

    /**
     * History list card stop summary (#710). With a saved day
     * layout the stops group by day, exactly the arrangement the
     * card's straight-line total is summed over; the original
     * route order must not sit unlabelled above that total. A
     * scheduled trip whose layout could not be read, or whose
     * schedule state is unknown, keeps the original chain but
     * labels it as the original order. Unscheduled trips keep the
     * plain chain. Stored title and stops are never rewritten.
     *
     * @param scheduled null when the schedule lookup failed (#225)
     * @param dayLabels one label per saved day, empty without a layout
     * @param dayStopNames stop names per saved day, same length
     */
    public static String cardSummary(String title, List<String> stopNames,
                                     Boolean scheduled,
                                     List<String> dayLabels,
                                     List<List<String>> dayStopNames) {
        if (stopNames == null || stopNames.isEmpty()) return "";
        if (grouped(dayLabels, dayStopNames))
            return groupedChain(dayLabels, dayStopNames);
        if (Boolean.FALSE.equals(scheduled))
            return routeSummary(title, stopNames);
        String chain = String.join(" → ", stopNames);
        boolean headlineIsChain = chain.equals(headline(title, stopNames));
        if (scheduled == null)
            return headlineIsChain ? "站点为原始顺序 · 分天状态未知"
                : "原始顺序（分天状态未知）：" + chain;
        return headlineIsChain ? "站点为原始顺序" : "原始顺序：" + chain;
    }

    /**
     * Date pattern for list/preview labels (#671): trips on the same
     * month, day and time in different years rendered identically,
     * yet each card directly opens/exports its own record. Outside
     * the current year the label carries the full year (as the notes
     * list already does); inside it the caller's shorter pattern
     * stands. The record id and timestamp are untouched.
     */
    public static String datePattern(long createdAt, long now,
                                     String sameYearPattern) {
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(createdAt);
        Calendar current = Calendar.getInstance();
        current.setTimeInMillis(now);
        return then.get(Calendar.YEAR) == current.get(Calendar.YEAR)
            ? sameYearPattern : "yyyy年M月d日 HH:mm";
    }

    public static HistoryDetail of(String title, String dateLabel, boolean demo,
                                   String snapshot, String preferences,
                                   List<String> stopNames, Boolean scheduled) {
        return of(title, dateLabel, demo, snapshot, preferences, stopNames,
            scheduled, false);
    }

    /**
     * @param routeEdited the stored route was edited after saving
     * (#549): title and stop chain follow the current stops, but the
     * snapshot is still the original arrangement. Label it as such --
     * as the profile preview already does (#253) -- instead of
     * presenting the replaced stop and its old durations as the new
     * route's plan. The original text itself is never rewritten.
     */
    public static HistoryDetail of(String title, String dateLabel, boolean demo,
                                   String snapshot, String preferences,
                                   List<String> stopNames, Boolean scheduled,
                                   boolean routeEdited) {
        return of(title, dateLabel, demo, snapshot, preferences, stopNames,
            scheduled, routeEdited, List.of(), List.of());
    }

    /**
     * With a saved day layout (#687) the stop chain groups by day
     * in schedule order -- a stop moved to day 2 must not sit
     * between day 1's stops in the original route order. The
     * stored title and snapshot are untouched, and an untitled
     * trip's headline follows schedule order. A scheduled trip
     * whose layout could not be read keeps the original chain but
     * labels it as such; unscheduled trips keep the plain chain.
     *
     * @param dayLabels one label per saved day, empty without a layout
     * @param dayStopNames stop names per saved day, same length
     */
    public static HistoryDetail of(String title, String dateLabel, boolean demo,
                                   String snapshot, String preferences,
                                   List<String> stopNames, Boolean scheduled,
                                   boolean routeEdited,
                                   List<String> dayLabels,
                                   List<List<String>> dayStopNames) {
        boolean grouped = grouped(dayLabels, dayStopNames);
        String name = headline(title, grouped
            ? scheduleOrder(dayStopNames) : stopNames);
        String caption = dateLabel + (demo ? " · 本地示例" : "")
            + (scheduled == null && stopNames != null && !stopNames.isEmpty()
                ? " · 分天状态暂时无法读取" : "")
            + (Boolean.TRUE.equals(scheduled) && !grouped
                && stopNames != null && !stopNames.isEmpty()
                ? " · 站点为原始顺序" : "");
        boolean hasSnapshot = snapshot != null && !snapshot.trim().isEmpty();
        // An applied day layout (#702) leaves the snapshot
        // describing the pre-layout walk while the chain above
        // groups by day; label it as the original arrangement
        // like a manual edit (#549) instead of presenting two
        // different walks as current. Text kept verbatim.
        String body = !hasSnapshot ? "（这份行程没有保存正文。）"
            : grouped && routeEdited
                ? "原始安排（不随手动编辑与分天调整更新，以上方分天分组为准）：\n"
                    + snapshot.trim()
            : grouped
                ? "原始安排（分天调整前的计划，以上方分天分组为准）：\n"
                    + snapshot.trim()
            : routeEdited ? "原始安排（不随手动编辑更新）：\n" + snapshot.trim()
            : snapshot.trim();
        String prefs = preferences == null ? "" : preferences.trim();
        String chain = grouped ? groupedChain(dayLabels, dayStopNames)
            : routeSummary(title, stopNames);
        boolean hasStops = stopNames != null && !stopNames.isEmpty();
        return new HistoryDetail(name, caption, body, prefs, chain, hasStops, scheduled);
    }
}
