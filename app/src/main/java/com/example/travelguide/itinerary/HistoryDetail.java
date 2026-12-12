package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Reading decision for the history detail page (issue #46), kept pure
 * so it is host-testable. Old text records and new route trips share
 * one page: full body never truncated, empty content stated honestly,
 * preferences only when saved, route actions only for route trips.
 */
public final class HistoryDetail {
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
                          boolean scheduled) {
        this.title = title;
        this.caption = caption;
        this.body = body;
        this.preferences = preferences;
        this.showPreferences = !preferences.isEmpty();
        this.stopChain = stopChain;
        this.showMapAction = !stopChain.isEmpty();
        this.showDaysAction = showMapAction;
        this.mapActionLabel = scheduled ? "地图行程（只读）" : "地图行程";
    }

    public static HistoryDetail of(String title, String dateLabel, boolean demo,
                                   String snapshot, String preferences,
                                   List<String> stopNames, boolean scheduled) {
        String name = title == null || title.trim().isEmpty()
            ? "未命名行程" : title.trim().replace(" · ", " → ");
        String caption = dateLabel + (demo ? " · 本地示例" : "");
        String body = snapshot == null || snapshot.trim().isEmpty()
            ? "（这份行程没有保存正文。）" : snapshot.trim();
        String prefs = preferences == null ? "" : preferences.trim();
        String chain = stopNames == null || stopNames.isEmpty()
            ? "" : String.join(" → ", stopNames);
        return new HistoryDetail(name, caption, body, prefs, chain, scheduled);
    }
}
