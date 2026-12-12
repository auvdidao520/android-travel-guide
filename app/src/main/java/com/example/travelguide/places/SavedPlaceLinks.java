package com.example.travelguide.places;

import android.content.Context;
import android.content.Intent;

import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.itinerary.ItineraryRoute;
import com.example.travelguide.notes.NotesStore;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** The notebook reads saved places without owning their storage. Call on a worker thread. */
public final class SavedPlaceLinks {
    private SavedPlaceLinks() {}


    /** One saved place as the 「我的」 preview renders it (issue #64). */
    public static final class SavedPreview {
        public final String id, name, category, address, description;
        public final boolean hasCoordinates;

        private SavedPreview(Place place) {
            id = place.id;
            name = place.name;
            category = place.category;
            address = place.address;
            description = place.description;
            hasCoordinates = place.hasCoordinates();
        }
    }

    /** Exact total plus newest previews from one read (issues #172, #260). */
    public static final class SavedSnapshot {
        public final int total;
        public final List<SavedPreview> recent;

        private SavedSnapshot(int total, List<SavedPreview> recent) {
            this.total = total;
            this.recent = recent;
        }
    }

    /**
     * One consistent snapshot for 「我的」: the exact total and the
     * newest {@code limit} previews come from a single store list, so
     * a save landing mid-refresh cannot show a total of 2 above 3
     * previews (issue #260). The total matches the list
     * PlacesActivity renders; forNotebook() is not a total, as it
     * drops places without coordinates (issue #172).
     */
    public static SavedSnapshot savedSnapshot(Context app, int limit) throws JSONException {
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            List<Place> all = db.list();
            List<SavedPreview> recent = new ArrayList<>();
            for (Place place : all) {
                if (recent.size() >= limit) break;
                recent.add(new SavedPreview(place));
            }
            return new SavedSnapshot(all.size(), recent);
        }
    }

    public static List<NotesStore.Pin> forNotebook(Context app) throws JSONException {
        List<Place> places = new ArrayList<>();
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            for (Place place : db.list()) {
                if (place.hasCoordinates()) places.add(place);
            }
        }
        // Same-name branches must be distinguishable before choosing
        // (#264): count names first so duplicates can carry their address.
        java.util.Map<String, Integer> nameCounts = new java.util.HashMap<>();
        for (Place place : places) {
            String name = place.name == null ? "" : place.name.trim();
            nameCounts.merge(name, 1, Integer::sum);
        }
        List<NotesStore.Pin> pins = new ArrayList<>();
        for (Place place : places) {
            String name = place.name == null ? "" : place.name.trim();
            // One non-conforming saved place must not hide the whole list:
            // truncate an over-long name, skip only the invalid entry.
            try {
                pins.add(new NotesStore.Pin(place.id,
                    candidateLabel(place, nameCounts.getOrDefault(name, 0) > 1)));
            } catch (IllegalArgumentException ignored) {
                continue;
            }
        }
        return pins;
    }

    /**
     * Chooser label for one candidate. A unique name stays plain; a
     * duplicate name gains its address (coordinates when no address is
     * saved) so two branches never render identically (#264). The pin id
     * is untouched, so selection still saves the chosen place itself.
     */
    static String candidateLabel(Place place, boolean duplicateName) {
        String name = place.name == null ? null : place.name.trim();
        if (!duplicateName || name == null || name.isEmpty()) return pinLabel(place.name);
        String detail = place.address == null ? "" : place.address.trim();
        if (detail.isEmpty()) detail = String.format(java.util.Locale.US,
            "%.5f, %.5f", place.latitude, place.longitude);
        String suffix = " · " + detail;
        if (name.length() + suffix.length() > 120) {
            int keep = Math.max(1, 120 - suffix.length());
            name = name.substring(0, Math.min(keep, name.length())).trim();
        }
        return pinLabel(name + suffix);
    }

    /** One replacement candidate: the stop to submit plus its address. */
    public static final class Replacement {
        public final ItineraryRoute.Stop stop;
        public final String address;

        private Replacement(ItineraryRoute.Stop stop, String address) {
            this.stop = stop;
            this.address = address;
        }
    }

    /**
     * Saved places the map editor may swap in (#229). The address
     * rides along so same-name candidates can be told apart in the
     * picker; dropping it here made identical rows save different
     * coordinates.
     */
    public static List<Replacement> forReplacement(Context app) throws JSONException {
        List<Replacement> candidates = new ArrayList<>();
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            for (Place place : db.list()) {
                ItineraryRoute.Stop stop = place.routeStop();
                if (stop != null) candidates.add(new Replacement(stop, place.address));
            }
        }
        return candidates;
    }

    /** Pin labels are capped at 120 chars; a longer POI name is truncated, not dropped. */
    static String pinLabel(String name) {
        if (name == null) return null;
        String label = name.trim();
        if (label.length() <= 120) return label;
        int end = 120;
        if (Character.isHighSurrogate(label.charAt(end - 1))) end--;
        return label.substring(0, end).trim();
    }

    /**
     * Saved places carrying coordinates, for supplementing a short
     * planner candidate list (#331). Call on a worker thread. Demo /
     * coordinate-less entries stay out via the caller's routeStop()
     * check, exactly as in the ordinary places entry.
     */
    static List<Place> savedWithCoordinates(Context app) throws JSONException {
        List<Place> places = new ArrayList<>();
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            for (Place place : db.list()) {
                if (place.hasCoordinates()) places.add(place);
            }
        }
        return places;
    }

    public static Intent openMap(Context app, String id) throws JSONException {
        if (id == null || id.isEmpty()) return null;
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            for (Place place : db.list()) {
                if (!id.equals(place.id) || !place.hasCoordinates()) continue;
                // Same factory as the places entry, so the pin keeps its id
                // and plannable-coordinate flag for AI itinerary (#171).
                return PlacesMapActivity.intent(app, List.of(place));
            }
        }
        return null;
    }

}
