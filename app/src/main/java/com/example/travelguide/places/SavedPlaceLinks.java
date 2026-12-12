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

    /**
     * Exact saved-places total, matching the list PlacesActivity renders.
     * forNotebook() is not a total: it drops places without coordinates and
     * stops at the 100-pin notebook cap, so counting it under-reported any
     * collection over 100 (issue #172).
     */
    public static int savedCount(Context app) throws JSONException {
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            return db.list().size();
        }
    }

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

    /** Newest saved places first (store order), capped at {@code limit}. */
    public static List<SavedPreview> recentSaved(Context app, int limit) throws JSONException {
        List<SavedPreview> recent = new ArrayList<>();
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            for (Place place : db.list()) {
                if (recent.size() >= limit) break;
                recent.add(new SavedPreview(place));
            }
        }
        return recent;
    }

    public static List<NotesStore.Pin> forNotebook(Context app) throws JSONException {
        List<NotesStore.Pin> pins = new ArrayList<>();
        try (PlaceStore db = new PlaceStore(app, DeviceItineraryStore.PLACE_OWNER)) {
            for (Place place : db.list()) {
                if (!place.hasCoordinates()) continue;
                // One non-conforming saved place must not hide the whole list:
                // truncate an over-long name, skip only the invalid entry.
                try {
                    pins.add(new NotesStore.Pin(place.id, pinLabel(place.name)));
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                if (pins.size() >= 100) break;
            }
        }
        return pins;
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
