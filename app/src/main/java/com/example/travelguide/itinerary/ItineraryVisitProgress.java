package com.example.travelguide.itinerary;

import java.util.HashSet;
import java.util.Set;

/** Progress is keyed by place identity, not display position or label. */
final class ItineraryVisitProgress {
    final int visited;
    final ItineraryRoute.Stop next;
    private final Set<String> ids;

    ItineraryVisitProgress(ItineraryRoute route, Set<String> saved) {
        ids = new HashSet<>();
        ItineraryRoute.Stop remaining = null;
        for (ItineraryRoute.Stop stop : route.stops()) {
            if (saved.contains(stop.id)) ids.add(stop.id);
            else if (remaining == null) remaining = stop;
        }
        visited = ids.size();
        next = remaining;
    }

    boolean hasVisited(String id) {
        return ids.contains(id);
    }
}
