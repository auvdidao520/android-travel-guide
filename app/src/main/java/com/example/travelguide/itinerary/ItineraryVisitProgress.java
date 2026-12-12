package com.example.travelguide.itinerary;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Progress is keyed by place identity, not display position or label.
 * The next stop is the first unvisited one in the order given: the
 * saved day schedule when one exists (#164), else the route order.
 */
final class ItineraryVisitProgress {
    final int visited;
    final ItineraryRoute.Stop next;
    private final Set<String> ids;

    /**
     * Order progress is judged in, or null when it is unknown. Once a
     * day layout is known to exist, an unreadable layout (no schedule
     * order) must not fall back to route order: that would name a
     * later day's stop as next (#224). Only a trip with no layout at
     * all follows route order.
     */
    static List<ItineraryRoute.Stop> order(boolean scheduled,
            List<ItineraryRoute.Stop> scheduleOrder,
            List<ItineraryRoute.Stop> routeStops) {
        if (scheduleOrder != null) return scheduleOrder;
        return scheduled ? null : routeStops;
    }

    ItineraryVisitProgress(ItineraryRoute route, Set<String> saved) {
        this(route.stops(), saved);
    }

    ItineraryVisitProgress(List<ItineraryRoute.Stop> order, Set<String> saved) {
        ids = new HashSet<>();
        ItineraryRoute.Stop remaining = null;
        for (ItineraryRoute.Stop stop : order) {
            if (saved.contains(stop.id)) ids.add(stop.id);
            else if (remaining == null) remaining = stop;
        }
        visited = ids.size();
        next = remaining;
    }

    boolean hasVisited(String id) {
        return ids.contains(id);
    }

    /**
     * One visit write that has been accepted by the page but whose
     * result the page has not yet seen (#367). It survives recreation
     * in saved state: the restored page may read progress from before
     * the write commits, so it replays this exact write -- idempotent
     * in the store -- unless its read already reflects it, and only
     * the final result refreshes the progress and next stop.
     */
    static final class PendingVisit {
        final String stopId;
        final boolean mark;
        final String expectedRoute;

        PendingVisit(String stopId, boolean mark, String expectedRoute) {
            this.stopId = stopId;
            this.mark = mark;
            this.expectedRoute = expectedRoute;
        }

        /** True when a restored read already shows this write's
         *  outcome, so replaying it would change nothing. Unknown
         *  progress (null) never counts as reflected. */
        boolean reflectedIn(Set<String> visited) {
            return visited != null && visited.contains(stopId) == mark;
        }
    }
}
