package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;

/**
 * Next-stop bar decision for the travel map home (issue #45), kept pure
 * so it is host-testable: the map panel feeds it the draft route's stop
 * names and the queried leg durations from {@link TripMapPreview}.
 *
 * The bar is fed a fresh draft with no visit progress, so the next stop
 * is the first stop (#269): a verifiable first leg does not mean the
 * first stop was visited, and its arrival time reads as unknown.
 * A leg duration is shown only when a road query verified it
 * ({@code roadSeconds > 0}); zero (never queried) and negative (query
 * found no road) both read as 用时未知， never an invented time.
 */
public final class NextStopBar {
    /** One adjacent leg: drawn mode (null = no road) and verified seconds. */
    public record Leg(Boolean walking, long roadSeconds) {}

    public final boolean visible;
    public final String nextStop;
    public final int nextIndex;
    public final int stopCount;
    /** Collapsed summary: next stop plus its verifiable leg time. */
    public final String summary;
    private final List<String> stops;
    private final List<Leg> legs;

    private NextStopBar(List<String> stops, List<Leg> legs) {
        this.stops = stops;
        this.legs = legs;
        this.visible = !stops.isEmpty();
        this.stopCount = stops.size();
        this.nextIndex = 0;
        this.nextStop = visible ? stops.get(nextIndex) : "";
        this.summary = visible
            ? "下一站 " + nextStop + " · " + legLabel(nextIndex - 1)
            : "";
    }

    public static NextStopBar of(List<String> stopNames, List<Leg> legs) {
        return new NextStopBar(
            stopNames == null ? List.of() : List.copyOf(stopNames),
            legs == null ? List.of() : List.copyOf(legs));
    }

    /** Expanded rows: every stop numbered, leg time into each later stop. */
    public List<String> expandedRows() {
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < stops.size(); i++) {
            String row = (i + 1) + "  " + stops.get(i);
            if (i > 0) row += "\n      " + legLabel(i - 1);
            rows.add(row);
        }
        return rows;
    }

    private String legLabel(int legIndex) {
        if (legIndex < 0 || legIndex >= legs.size()) return "用时未知";
        Leg leg = legs.get(legIndex);
        if (leg == null || leg.roadSeconds() <= 0) return "用时未知";
        String mode = leg.walking() == null ? "" : leg.walking() ? "步行 " : "驾车 ";
        return mode + formatDuration(leg.roadSeconds());
    }

    static String formatDuration(long seconds) {
        if (seconds < 60) return "不到 1 分钟";
        long minutes = Math.round(seconds / 60.0);
        return minutes < 60 ? minutes + " 分钟"
            : minutes / 60 + " 小时" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " 分钟");
    }
}
