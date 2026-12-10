package com.example.travelguide.places;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.notes.NotesStore;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** The notebook reads saved places without owning their storage. Call on a worker thread. */
public final class SavedPlaceLinks {
    private SavedPlaceLinks() {}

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
                ArrayList<String> names = new ArrayList<>(), labels = new ArrayList<>();
                names.add(place.name); labels.add(place.demo ? "本地示例" : place.address);
                return new Intent(app, PlacesMapActivity.class)
                    .putStringArrayListExtra("names", names)
                    .putStringArrayListExtra("labels", labels)
                    .putExtra("coordinates", new double[]{place.longitude, place.latitude})
                    .putExtra("configured", hasKey(app));
            }
        }
        return null;
    }

    private static boolean hasKey(Context app) {
        try {
            var info = app.getPackageManager().getApplicationInfo(app.getPackageName(), PackageManager.GET_META_DATA);
            String key = info.metaData == null ? null : info.metaData.getString("com.amap.api.v2.apikey");
            return key != null && !key.trim().isEmpty();
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
