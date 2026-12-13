package com.example.travelguide;

import java.util.List;

/**
 * Per-record preview decision for 「我的」 (issue #64, left icons from
 * #66), kept pure so it is host-testable: the activity reads the newest
 * device-local records off-thread and renders exactly these rows.
 * Loading, empty and failed stay distinct; nothing is invented for a
 * fresh install, and a failed read never presents stale rows.
 */
public final class ProfilePreview {
    private ProfilePreview() {}

    public static final int RECENT_LIMIT = 3;

    public enum Kind {
        HISTORY("历", "历史行程"),
        SAVED("藏", "收藏地点"),
        NOTE("记", "游记");

        /** Left linear-icon glyph for every row of this category (#66). */
        public final String glyph;
        public final String label;

        Kind(String glyph, String label) {
            this.glyph = glyph;
            this.label = label;
        }
    }

    public enum State { LOADING, EMPTY, FAILED, ROWS }

    public static final class Row {
        public final String id;
        public final String title;
        public final String summary;
        /** Full text revealed when this single row is expanded. */
        public final String detail;

        private Row(String id, String title, String summary, String detail) {
            this.id = id;
            this.title = title;
            this.summary = summary;
            this.detail = detail;
        }
    }

    public static final class Section {
        public final State state;
        public final List<Row> rows;

        private Section(State state, List<Row> rows) {
            this.state = state;
            this.rows = rows;
        }

        public static Section loading() {
            return new Section(State.LOADING, List.of());
        }

        /** Newest {@link #RECENT_LIMIT} rows, in the order read. */
        public static Section of(List<Row> newestFirst, boolean failed) {
            if (failed) return new Section(State.FAILED, List.of());
            if (newestFirst == null || newestFirst.isEmpty())
                return new Section(State.EMPTY, List.of());
            int end = Math.min(RECENT_LIMIT, newestFirst.size());
            return new Section(State.ROWS, List.copyOf(newestFirst.subList(0, end)));
        }
    }

    /** How a 「在地图查看」 tap on a saved preview ended (issue #259). */
    public enum SavedMapOutcome { OPEN, REMOVED, READ_FAILED }

    /**
     * A transient storage read failure must not be reported as the
     * place having been removed: only a successful read that finds
     * no coordinate-bearing entry is REMOVED, a failed read is
     * READ_FAILED so the user can retry, and a found entry opens.
     */
    public static SavedMapOutcome savedMapOutcome(boolean readFailed, boolean found) {
        if (readFailed) return SavedMapOutcome.READ_FAILED;
        return found ? SavedMapOutcome.OPEN : SavedMapOutcome.REMOVED;
    }

    /** When a finished saved-map read may act on its outcome (#354). */
    public enum SavedMapDelivery { DELIVER, DEFER, DROP }

    /**
     * The read is async: by the time it finishes the user may already
     * have switched from 「我的」 to another tab, leaving this page
     * paused but alive. Launching then would cover the page now in
     * front, so a paused page defers the outcome until it resumes;
     * a finishing/destroyed page drops it. Only a resumed page
     * delivers (opens the map or shows the toast) at once.
     */
    public static SavedMapDelivery savedMapDelivery(boolean gone, boolean resumed) {
        if (gone) return SavedMapDelivery.DROP;
        return resumed ? SavedMapDelivery.DELIVER : SavedMapDelivery.DEFER;
    }

    /** Toast for a non-opening outcome; null when the map opens. */
    public static String savedMapMessage(SavedMapOutcome outcome) {
        switch (outcome) {
            case REMOVED: return "这个地点已不在本机收藏中。";
            case READ_FAILED: return "暂时无法读取收藏，请重试。";
            default: return null;
        }
    }

    /** One expanded row per section; tapping the open row collapses it. */
    public static String toggle(String expandedId, String tappedId) {
        return tappedId != null && tappedId.equals(expandedId) ? null : tappedId;
    }

    /**
     * Expanded row ids restored after recreation (issue #261), one
     * slot per kind: blanks collapse, overflow is dropped, missing
     * kinds stay collapsed. A stale id matches no rendered row, so a
     * deleted record never reappears expanded.
     */
    public static String[] restoreExpanded(String[] saved) {
        String[] restored = new String[Kind.values().length];
        if (saved == null) return restored;
        for (int i = 0; i < Math.min(saved.length, restored.length); i++) {
            String id = saved[i];
            restored[i] = id == null || id.trim().isEmpty() ? null : id;
        }
        return restored;
    }

    public static Row history(long id, String title, String dateLabel, boolean demo,
                              String snapshot, String preferences, boolean routeEdited,
                              List<String> currentStops) {
        return history(id, title, dateLabel, demo, snapshot, preferences,
            routeEdited, currentStops, List.of(), List.of(), Boolean.FALSE);
    }

    /**
     * With a saved day layout (#805) the expanded preview groups
     * stops by day -- the current arrangement -- and labels the
     * snapshot as the original plan, instead of calling the
     * pre-layout stop order the current route. A scheduled trip
     * whose layout could not be read keeps the original chain
     * labelled as the original order. Title and snapshot text are
     * never rewritten.
     */
    public static Row history(long id, String title, String dateLabel, boolean demo,
                              String snapshot, String preferences, boolean routeEdited,
                              List<String> currentStops,
                              List<String> dayLabels,
                              List<List<String>> dayStopNames,
                              Boolean scheduled) {
        String summary = dateLabel + (demo ? " · 本地示例" : "");
        String currentTitle = fallback(title, "未命名行程").replace(" · ", " → ");
        String detail = text(snapshot);
        boolean grouped = dayLabels != null && dayStopNames != null
            && !dayLabels.isEmpty() && dayLabels.size() == dayStopNames.size();
        if (grouped) {
            StringBuilder groups = new StringBuilder("当前分天安排：");
            for (int i = 0; i < dayLabels.size(); i++) {
                List<String> day = dayStopNames.get(i);
                groups.append("\n").append(dayLabels.get(i)).append("：")
                    .append(day == null || day.isEmpty()
                        ? "（无站点）" : String.join(" → ", day));
            }
            detail = groups + "\n\n原始安排（"
                + (routeEdited ? "不随手动编辑与分天调整更新" : "分天调整前的计划")
                + "，以上方分天分组为准）：\n" + detail;
        } else if (Boolean.TRUE.equals(scheduled)
                && currentStops != null && !currentStops.isEmpty()) {
            detail = "原始顺序（分天安排暂时无法读取）："
                + String.join(" → ", currentStops)
                + "\n\n原始安排：\n" + detail;
        } else if (routeEdited) {
            // The route was updated by a history edit but the snapshot
            // is still the original plan (#253): show the current stops
            // first and label the snapshot as the original arrangement,
            // as the map detail does, so a replaced stop is never
            // presented as part of the current route. The stops come
            // from the structured route, never the title (#669): an
            // imported trip's custom title is kept as-is on edit, so
            // reading it as the stop chain would name the title itself
            // the current stop and hide the stops actually saved.
            String stops = currentStops == null ? ""
                : String.join(" → ", currentStops);
            detail = (stops.isEmpty() ? "" : "当前站点：" + stops + "\n\n")
                + "原始安排（不随手动编辑更新）：\n" + detail;
        }
        if (preferences != null && !preferences.trim().isEmpty())
            detail += "\n\n偏好：" + preferences.trim();
        return new Row(Long.toString(id), currentTitle, summary, detail);
    }

    public static Row saved(String id, String name, String category,
                            String address, String description) {
        String summary = fallback(address, fallback(category, "收藏地点"));
        String detail = text(description);
        if (address != null && !address.trim().isEmpty())
            detail = detail.isEmpty() ? address.trim() : detail + "\n\n" + address.trim();
        if (detail.isEmpty()) detail = summary;
        return new Row(id, fallback(name, "未命名地点"), summary, detail);
    }

    public static Row note(String id, String title, String body, String pinLabel,
                           String dateLabel, boolean imported) {
        String summary = (imported ? "收到的游记 · " : "") + dateLabel
            + (pinLabel == null || pinLabel.trim().isEmpty() ? "" : " · " + pinLabel.trim());
        String detail = body == null || body.trim().isEmpty() ? "（没有正文）" : body.trim();
        // Expanded preview shows the saved place as plain text (#262);
        // a received note's place is not a local pin link.
        if (pinLabel != null && !pinLabel.trim().isEmpty())
            detail = pinLabel.trim() + "\n\n" + detail;
        return new Row(id, fallback(title, "未命名游记"), summary, detail);
    }

    private static String fallback(String value, String standIn) {
        return value == null || value.trim().isEmpty() ? standIn : value.trim();
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }
}
