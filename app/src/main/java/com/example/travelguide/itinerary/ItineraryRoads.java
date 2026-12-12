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

    /**
     * Whether one leg's geometry actually reached the map: every line's
     * {@code addPolyline} returned an overlay. The SDK swallows renderer
     * failures and returns null (#255), so a found route whose polyline
     * was never added must not count as drawn.
     */
    static boolean legDrawn(List<Boolean> overlaysAdded) {
        return overlaysAdded != null && !overlaysAdded.isEmpty()
            && overlaysAdded.stream().allMatch(Boolean.TRUE::equals);
    }

    /**
     * Whether the first visible road result may frame the whole
     * route (#425): only while the user has not moved the camera.
     * A manually zoomed-in view keeps its framing and merely gains
     * the polyline; later results never refit either way.
     */
    static boolean fitOnFirstRoad(boolean firstVisible, boolean userMovedCamera) {
        return firstVisible && !userMovedCamera;
    }

    /** Road status separating "route found" from "road drawn" (#255). */
    static String drawStatus(int drawn, int found, int total, String transport) {
        return drawStatus(drawn, found, total, transport, 0);
    }

    /**
     * Road and stop status checked separately (#604): a null
     * {@code addMarker} leaves a stop unnumbered even when every
     * road drew, so the missing stops are named alongside the road
     * count -- never folded into a complete-success line -- with
     * the redraw affordance the status chip offers.
     */
    static String drawStatus(int drawn, int found, int total, String transport,
                             int missingStops) {
        String roads;
        if (found <= 0) {
            roads = missingStops > 0
                ? "未绘制" + transport + "路线。"
                : "未绘制" + transport + "路线，地图只显示站点。";
        } else if (drawn >= found) {
            roads = "已绘制 " + found + " / " + total + " 段高德" + transport + "路线。";
        } else {
            // The geometry is already in hand, so offer the same
            // in-place redraw a missing stop gets (#638).
            roads = "已查到 " + found + " / " + total + " 段高德" + transport + "路线，其中 "
                + drawn + " 段已绘制，" + (found - drawn) + " 段未能画到地图上，点此重绘。";
        }
        if (missingStops <= 0) return roads;
        // One redraw offer covers both misses; do not repeat it.
        return roads + "有 " + missingStops + " 个站点未能画到地图上"
            + (drawn < found ? "。" : "，点此重绘。");
    }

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
