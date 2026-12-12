package com.example.travelguide.places;

import com.example.travelguide.itinerary.ItineraryRoute;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

final class Place {
    final String id, category, name, description, address, type, hours, cost, duration, photo;
    /** Compliant photo candidates in order (#454); photo is the first. */
    final List<String> photos;
    final double longitude, latitude;
    final boolean demo;

    Place(String id, String category, String name, String description, String address,
          String type, String hours, String cost, String duration, String photo,
          double longitude, double latitude, boolean demo) {
        this(id, category, name, description, address, type, hours, cost, duration,
            photo == null || photo.trim().isEmpty()
                ? Collections.emptyList() : Collections.singletonList(photo),
            longitude, latitude, demo);
    }

    Place(String id, String category, String name, String description, String address,
          String type, String hours, String cost, String duration, List<String> photos,
          double longitude, double latitude, boolean demo) {
        this.id = id; this.category = category; this.name = name; this.description = description;
        this.address = address; this.type = type; this.hours = hours; this.cost = cost;
        this.duration = duration;
        // Only compliant candidates travel with the place (#454);
        // the source rule is applied here so saved rows re-validate.
        this.photos = Collections.unmodifiableList(
            PlacePhotoOutcome.candidates(photos));
        this.photo = this.photos.isEmpty() ? "" : this.photos.get(0);
        this.longitude = longitude;
        this.latitude = latitude; this.demo = demo;
    }

    boolean hasCoordinates() {
        return longitude >= -180 && longitude <= 180 && latitude >= -90 && latitude <= 90;
    }

    /**
     * One-line form of a stored name for planning. Rescue names saved
     * before import normalization (#219): a stored newline must not
     * make a real coordinate read as missing. Shared by every entry
     * that rebuilds a Stop from a stored name (#472), so the saved
     * list and the place's own map accept the same place.
     */
    static String routeName(String stored) {
        // Same blank rule as the planner backend (#445): full-width
        // and other Unicode spaces count as blank, so a stored
        // blank-only name yields no stop instead of sinking the trip.
        return stored == null ? null
            : stored.replaceAll(
                "[\\s\\p{Cc}\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+",
                " ").strip();
    }

    ItineraryRoute.Stop routeStop() {
        if (demo || !hasCoordinates()) return null;
        String routeName = routeName(name);
        if (routeName == null || routeName.isEmpty()) return null;
        try { return new ItineraryRoute.Stop(id, routeName, longitude, latitude); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    JSONObject json() throws JSONException {
        JSONObject obj = new JSONObject().put("id", id).put("category", category).put("name", name)
            .put("description", description).put("address", address).put("type", type)
            .put("hours", hours).put("cost", cost).put("duration", duration).put("photo", photo)
            .put("photos", new JSONArray(photos)).put("demo", demo);
        if (hasCoordinates()) obj.put("longitude", longitude).put("latitude", latitude);
        return obj;
    }

    static Place fromSaved(JSONObject obj) throws JSONException {
        // Rows saved before #454 carry only the single photo; newer
        // rows carry every candidate. Either way the constructor
        // re-applies the source filter.
        java.util.List<String> saved = new java.util.ArrayList<>();
        JSONArray candidates = obj.optJSONArray("photos");
        if (candidates != null) {
            for (int i = 0; i < candidates.length(); i++)
                saved.add(candidates.optString(i));
        } else if (!obj.optString("photo").isEmpty()) {
            saved.add(obj.optString("photo"));
        }
        return new Place(obj.getString("id"), obj.getString("category"), obj.getString("name"),
            obj.optString("description"), obj.optString("address"), obj.optString("type"),
            obj.optString("hours"), obj.optString("cost"), obj.optString("duration"), saved,
            obj.optDouble("longitude", Double.NaN), obj.optDouble("latitude", Double.NaN), obj.optBoolean("demo"));
    }
}
