package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** This screen's AMap geometry, keyed by directed adjacent coordinates and transport mode. */
final class ItineraryRoads {
    private record Endpoint(String id, double latitude, double longitude) {
        static Endpoint of(ItineraryRoute.Stop stop) {
            return new Endpoint(stop.id, stop.latitude, stop.longitude);
        }
    }

    private record Leg(Endpoint from, Endpoint to) {
        static Leg of(RouteEstimate.Segment segment) {
            return new Leg(Endpoint.of(segment.from()), Endpoint.of(segment.to()));
        }
    }

    private final List<Leg> adjacent = new ArrayList<>();
    private final Map<Leg, EnumMap<RouteEstimate.Mode, RouteEstimate.Result>> results = new HashMap<>();

    void show(ItineraryRoute route) {
        adjacent.clear();
        for (int i = 1; i < route.stops().size(); i++) adjacent.add(Leg.of(RouteEstimate.segment(route, i - 1)));
        results.keySet().retainAll(adjacent);
    }

    int legCount() { return adjacent.size(); }

    /** Drop every queried road; the route itself stays so a new explicit query can redraw. */
    void clear() { results.clear(); }

    boolean reset(RouteEstimate.Segment segment, RouteEstimate.Mode visibleMode) {
        var previous = results.remove(Leg.of(segment));
        return previous != null && previous.containsKey(visibleMode);
    }

    boolean receive(RouteEstimate.Segment segment, RouteEstimate.Mode mode, RouteEstimate.Result result) {
        Leg leg = Leg.of(segment);
        if (!adjacent.contains(leg)) return false;
        if (result.lines().isEmpty()) {
            var modes = results.get(leg);
            if (modes == null) return false;
            boolean changed = modes.remove(mode) != null;
            if (modes.isEmpty()) results.remove(leg);
            return changed;
        }
        results.computeIfAbsent(leg, unused -> new EnumMap<>(RouteEstimate.Mode.class)).put(mode, result);
        return true;
    }

    List<RouteEstimate.Result> visible(RouteEstimate.Mode mode) {
        List<RouteEstimate.Result> ordered = new ArrayList<>();
        for (Leg leg : adjacent) {
            var modes = results.get(leg);
            if (modes != null && modes.containsKey(mode)) ordered.add(modes.get(mode));
        }
        return ordered;
    }
}
