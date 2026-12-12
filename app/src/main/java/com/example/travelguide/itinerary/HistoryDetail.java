package com.example.travelguide.itinerary;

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
                          Boolean scheduled) {
        this.title = title;
        this.caption = caption;
        this.body = body;
        this.preferences = preferences;
        this.showPreferences = !preferences.isEmpty();
        this.stopChain = stopChain;
        this.showMapAction = !stopChain.isEmpty();
        this.showDaysAction = showMapAction;
        // Null means the schedule lookup failed (#225): label it unknown
        // instead of presenting the trip as unscheduled and editable.
        this.mapActionLabel = scheduled == null ? "地图行程（分天状态未知）"
            : scheduled ? "地图行程（只读）" : "地图行程";
    }

    /**
     * History headline for one trip (issue #240). With structured stops
     * the arrows go between stops only, so a stop name containing the
     * separator ("西湖 · 湖滨码头") keeps its punctuation and no phantom
     * stop appears. Without stop data the stored title is shown exactly
     * as written; guessing its separators rewrites real names.
     */
    public static String headline(String title, List<String> stopNames) {
        if (stopNames != null && !stopNames.isEmpty())
            return String.join(" → ", stopNames);
        return title == null || title.trim().isEmpty() ? "未命名行程" : title.trim();
    }

    public static HistoryDetail of(String title, String dateLabel, boolean demo,
                                   String snapshot, String preferences,
                                   List<String> stopNames, Boolean scheduled) {
        String name = headline(title, stopNames);
        String caption = dateLabel + (demo ? " · 本地示例" : "")
            + (scheduled == null && stopNames != null && !stopNames.isEmpty()
                ? " · 分天状态暂时无法读取" : "");
        String body = snapshot == null || snapshot.trim().isEmpty()
            ? "（这份行程没有保存正文。）" : snapshot.trim();
        String prefs = preferences == null ? "" : preferences.trim();
        String chain = stopNames == null || stopNames.isEmpty()
            ? "" : String.join(" → ", stopNames);
        return new HistoryDetail(name, caption, body, prefs, chain, scheduled);
    }
}
