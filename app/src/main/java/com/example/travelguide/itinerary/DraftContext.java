package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Whether the current draft has diverged from the places originally
 * sent with the request, for the conversation context card (#758).
 * Pure Java so the identity rules can be host-tested without Android.
 *
 * <p>Divergence is decided by stop identity -- place id, coordinates
 * and order -- never by display name: swapping 入口 (west) for a
 * different 入口 (east) changes the trip while both titles read the
 * same, and the card used to present that edited draft as unchanged.
 * A changed stop whose name also belongs to a different stop keeps
 * its coordinates in the title, the same disambiguation the
 * replacement picker uses (#229), so the two same-name places stay
 * tellable apart. The original-input card is untouched and keeps
 * showing the submitted names (#470).
 */
final class DraftContext {
    private DraftContext() { }

    /**
     * One stop's identity. Coordinates may be NaN when only the
     * original ids survived (restored state without the selected
     * route); unknown coordinates then simply do not vote.
     */
    record Stop(String id, String name, double longitude, double latitude) { }

    /**
     * Title for the 「当前草案」 line, or null when the draft is still
     * the original input (or there is no draft yet). With no recorded
     * original the draft title is shown as-is.
     */
    static String plannedTitle(List<Stop> original, List<Stop> planned) {
        if (planned == null || planned.isEmpty()) return null;
        if (original != null && !original.isEmpty()
                && sameIdentity(original, planned)) return null;
        List<String> labels = new ArrayList<>(planned.size());
        for (Stop stop : planned) labels.add(label(stop, original, planned));
        return String.join("  ·  ", labels);
    }

    private static boolean sameIdentity(List<Stop> original, List<Stop> planned) {
        if (original.size() != planned.size()) return false;
        for (int i = 0; i < original.size(); i++)
            if (!sameStop(original.get(i), planned.get(i))) return false;
        return true;
    }

    /** Same place at the same spot; the display name does not vote. */
    private static boolean sameStop(Stop a, Stop b) {
        if (a.id() == null ? b.id() != null : !a.id().equals(b.id()))
            return false;
        return sameCoordinate(a.longitude(), b.longitude())
            && sameCoordinate(a.latitude(), b.latitude());
    }

    private static boolean sameCoordinate(double a, double b) {
        return Double.isNaN(a) || Double.isNaN(b) || a == b;
    }

    private static String label(Stop stop, List<Stop> original,
            List<Stop> planned) {
        if (!nameCollides(stop, original) && !nameCollides(stop, planned))
            return stop.name();
        if (Double.isNaN(stop.longitude()) || Double.isNaN(stop.latitude()))
            return stop.name();
        return stop.name() + "（" + String.format(Locale.CHINA,
            "%.5f, %.5f", stop.latitude(), stop.longitude()) + "）";
    }

    /** Another stop -- different place or spot -- carries this name. */
    private static boolean nameCollides(Stop stop, List<Stop> stops) {
        if (stops == null) return false;
        for (Stop other : stops)
            if (other != stop && stop.name().equals(other.name())
                    && !sameStop(stop, other)) return true;
        return false;
    }
}
