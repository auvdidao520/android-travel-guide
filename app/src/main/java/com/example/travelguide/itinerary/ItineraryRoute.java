package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ordered coordinate snapshots from real selected places, independent of estimated travel time. */
public final class ItineraryRoute {
    private final List<Stop> stops;

    private ItineraryRoute(List<Stop> stops) {
        if (stops == null || stops.isEmpty() || stops.size() > 3) throw new IllegalArgumentException("Invalid stop count");
        Set<String> ids = new HashSet<>();
        for (Stop stop : stops) {
            if (stop == null || !ids.add(stop.id)) throw new IllegalArgumentException("Missing or duplicate stop");
        }
        this.stops = Collections.unmodifiableList(new ArrayList<>(stops));
    }

    public static final class Stop {
        public final String id, name;
        public final double longitude, latitude;

        public Stop(String id, String name, double longitude, double latitude) {
            // Reuse the provider ID and name rules used by the planner.
            new OvsaClient.Poi(id, name);
            if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180
                    || !Double.isFinite(latitude) || latitude < -90 || latitude > 90) {
                throw new IllegalArgumentException("Invalid coordinates");
            }
            this.id = id;
            this.name = name;
            this.longitude = longitude;
            this.latitude = latitude;
        }
    }

    /**
     * IDs that may be offered for planning, from one pass over the
     * candidates (#563): the picker used to call {@link #ordered}
     * once per candidate, rebuilding this index every time, so a
     * large saved list cost candidates-squared checks on the UI
     * thread before the dialog appeared. The identical stop listed
     * twice is one place; only a same-ID candidate disagreeing on
     * name or coordinates is ambiguous and excluded, exactly as
     * {@link #ordered} excludes it. Candidate order is kept and
     * nothing is truncated.
     */
    public static Set<String> plannableIds(List<Stop> candidates) {
        // LinkedHashMap keeps first-seen candidate order.
        Map<String, Stop> byId = new LinkedHashMap<>();
        Set<String> ambiguous = new HashSet<>();
        if (candidates != null) for (Stop candidate : candidates) {
            if (candidate == null) continue;
            Stop prior = byId.putIfAbsent(candidate.id, candidate);
            if (prior != null && (!prior.name.equals(candidate.name)
                    || prior.longitude != candidate.longitude
                    || prior.latitude != candidate.latitude)) {
                ambiguous.add(candidate.id);
            }
        }
        Set<String> plannable = new LinkedHashSet<>();
        for (String id : byId.keySet())
            if (!ambiguous.contains(id)) plannable.add(id);
        return plannable;
    }

    public static ItineraryRoute ordered(List<Stop> candidates, List<String> ids) {
        if (candidates == null || ids == null || ids.isEmpty() || ids.size() > 3) return null;
        Map<String, Stop> byId = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        for (Stop candidate : candidates) {
            if (candidate == null) continue;
            Stop prior = byId.putIfAbsent(candidate.id, candidate);
            // The identical stop listed twice is one place; only a same-ID
            // candidate disagreeing on name or coordinates is ambiguous.
            if (prior != null && (!prior.name.equals(candidate.name)
                    || prior.longitude != candidate.longitude
                    || prior.latitude != candidate.latitude)) {
                ambiguous.add(candidate.id);
            }
        }
        Set<String> seen = new HashSet<>();
        List<Stop> ordered = new ArrayList<>();
        for (String id : ids) {
            Stop stop = byId.get(id);
            if (stop == null || ambiguous.contains(id) || !seen.add(id)) return null;
            ordered.add(stop);
        }
        return new ItineraryRoute(ordered);
    }

    public List<Stop> stops() { return stops; }

    String title() {
        List<String> names = new ArrayList<>();
        for (Stop stop : stops) names.add(stop.name);
        return String.join(" · ", names);
    }

    public ItineraryRoute move(int index, int target) {
        if (index == target) return this;
        List<Stop> moved = new ArrayList<>(stops);
        Stop stop = moved.remove(index);
        moved.add(target, stop);
        return new ItineraryRoute(moved);
    }

    public ItineraryRoute replace(int index, Stop stop) {
        List<Stop> changed = new ArrayList<>(stops);
        changed.set(index, stop);
        return new ItineraryRoute(changed);
    }

    public String toJson() {
        JSONArray array = new JSONArray();
        try {
            for (Stop stop : stops) {
                array.put(new JSONObject().put("id", stop.id).put("name", stop.name)
                    .put("lon", stop.longitude).put("lat", stop.latitude));
            }
            return array.toString();
        } catch (JSONException invalid) {
            throw new IllegalStateException("Invalid persisted route", invalid);
        }
    }

    public static ItineraryRoute parse(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 4_000) return null;
        try {
            JSONArray array = new JSONArray(raw);
            if (array.length() < 1 || array.length() > 3) return null;
            List<Stop> parsed = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject row = array.getJSONObject(i);
                Object lon = row.get("lon"), lat = row.get("lat");
                if (!(lon instanceof Number) || !(lat instanceof Number)) return null;
                parsed.add(new Stop(row.getString("id"), row.getString("name"),
                    ((Number) lon).doubleValue(), ((Number) lat).doubleValue()));
            }
            return new ItineraryRoute(parsed);
        } catch (JSONException | IllegalArgumentException invalid) {
            return null;
        }
    }
}
