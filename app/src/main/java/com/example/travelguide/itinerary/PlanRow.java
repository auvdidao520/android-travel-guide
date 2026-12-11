package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;

/**
 * One displayed itinerary row. The kind comes from the draft structure that
 * produced the row (a stop, a leg, or a note), never from the text: a place
 * may legally be named 「建议从南门进」 or 「提示：南门集合」 and must still
 * render as a numbered stop (#113), while real transport suggestions and
 * tips stay unnumbered detail rows.
 */
record PlanRow(Kind kind, String text) {
    enum Kind { STOP, TRANSPORT, TIP }

    static PlanRow stop(String text) { return new PlanRow(Kind.STOP, text); }
    static PlanRow transport(String text) { return new PlanRow(Kind.TRANSPORT, text); }
    static PlanRow tip(String text) { return new PlanRow(Kind.TIP, text); }

    boolean numbered() { return kind == Kind.STOP; }

    /**
     * Rows for an applied in-session edit (#148). A transport label is
     * carried over only for a leg the edit never touched -- still adjacent,
     * same direction, both endpoint coordinates unchanged -- exactly the
     * legs whose road the map keeps (#123); every changed or new leg gets
     * no old mode or duration. Tips are withdrawn as before: they may
     * describe the replaced stop or the old order. The pre-edit rows are
     * read structurally (STOP rows in route order, a TRANSPORT row belongs
     * to the leg after the stop above it), never by text; rows that do not
     * align with {@code before} attribute nothing, leaving stop names only.
     */
    static ArrayList<PlanRow> afterEdit(ItineraryRoute before, List<PlanRow> rows,
            ItineraryRoute edit) {
        ArrayList<PlanRow> result = new ArrayList<>();
        if (edit == null) return result;
        PlanRow[] legLabels = alignedLegLabels(before, rows);
        List<ItineraryRoute.Stop> stops = edit.stops();
        for (int i = 0; i < stops.size(); i++) {
            result.add(stop(stops.get(i).name));
            if (legLabels == null || i + 1 >= stops.size()) continue;
            PlanRow surviving = survivingLabel(before, legLabels, stops.get(i), stops.get(i + 1));
            if (surviving != null) result.add(surviving);
        }
        return result;
    }

    /** Transport row per pre-edit leg, or null when rows do not align with the route. */
    private static PlanRow[] alignedLegLabels(ItineraryRoute before, List<PlanRow> rows) {
        if (before == null || rows == null) return null;
        List<ItineraryRoute.Stop> stops = before.stops();
        PlanRow[] labels = new PlanRow[Math.max(0, stops.size() - 1)];
        int stopIndex = -1;
        for (PlanRow row : rows) {
            if (row == null) return null;
            switch (row.kind()) {
                case STOP -> {
                    stopIndex++;
                    if (stopIndex >= stops.size()
                            || !stops.get(stopIndex).name.equals(row.text())) return null;
                }
                case TRANSPORT -> {
                    if (stopIndex < 0 || stopIndex >= labels.length
                            || labels[stopIndex] != null) return null;
                    labels[stopIndex] = row;
                }
                case TIP -> { }
            }
        }
        return stopIndex == stops.size() - 1 ? labels : null;
    }

    /** The old label for this directed pair, only if both endpoints kept their coordinates. */
    private static PlanRow survivingLabel(ItineraryRoute before, PlanRow[] labels,
            ItineraryRoute.Stop from, ItineraryRoute.Stop to) {
        List<ItineraryRoute.Stop> stops = before.stops();
        for (int i = 0; i < labels.length; i++) {
            ItineraryRoute.Stop oldFrom = stops.get(i), oldTo = stops.get(i + 1);
            if (oldFrom.id.equals(from.id) && oldTo.id.equals(to.id)
                    && oldFrom.latitude == from.latitude && oldFrom.longitude == from.longitude
                    && oldTo.latitude == to.latitude && oldTo.longitude == to.longitude) {
                return labels[i];
            }
        }
        return null;
    }

    // Saved-state form: a control-char marker plus a kind code, so the kind
    // survives recreation without ever being re-derived from the text.
    String encode() {
        char code = switch (kind) {
            case STOP -> 'S';
            case TRANSPORT -> 'R';
            case TIP -> 'N';
        };
        return "\u0001" + code + text;
    }

    static PlanRow decode(String stored) {
        if (stored.length() >= 2 && stored.charAt(0) == '\u0001') {
            String text = stored.substring(2);
            return switch (stored.charAt(1)) {
                case 'S' -> stop(text);
                case 'R' -> transport(text);
                case 'N' -> tip(text);
                default -> stop(text);
            };
        }
        // Rows saved before kinds existed carry no marker; only those fall
        // back to the old prefix reading, exactly as they rendered then.
        if (stored.startsWith("建议")) return transport(stored);
        if (stored.startsWith("提示：")) return tip(stored);
        return stop(stored);
    }
}
