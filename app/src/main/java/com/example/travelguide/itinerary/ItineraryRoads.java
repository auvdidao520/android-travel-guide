package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * This screen's AMap geometry, keyed by directed leg coordinates and
 * transport mode. The registered legs are exactly the legs the road
 * query offers (same-day neighbours once a day layout is saved), so a
 * valid result for a queried leg is never discarded here (#210).
 */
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

    private final List<Leg> legs = new ArrayList<>();
    private final Map<Leg, EnumMap<RouteEstimate.Mode, RouteEstimate.Result>> results = new HashMap<>();

    void show(List<RouteEstimate.Segment> segments) {
        legs.clear();
        for (RouteEstimate.Segment segment : segments) legs.add(Leg.of(segment));
        results.keySet().retainAll(legs);
    }

    int legCount() { return legs.size(); }

    /** Drop every queried road; the route itself stays so a new explicit query can redraw. */
    void clear() { results.clear(); }

    boolean reset(RouteEstimate.Segment segment, RouteEstimate.Mode visibleMode) {
        var previous = results.remove(Leg.of(segment));
        return previous != null && previous.containsKey(visibleMode);
    }

    boolean receive(RouteEstimate.Segment segment, RouteEstimate.Mode mode, RouteEstimate.Result result) {
        Leg leg = Leg.of(segment);
        if (!legs.contains(leg)) return false;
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
        for (Leg leg : legs) {
            var modes = results.get(leg);
            if (modes != null && modes.containsKey(mode)) ordered.add(modes.get(mode));
        }
        return ordered;
    }
}
