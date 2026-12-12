package com.example.travelguide.places;

import com.example.travelguide.itinerary.ItineraryRoute;

import org.json.JSONException;
import org.json.JSONObject;

final class Place {
    final String id, category, name, description, address, type, hours, cost, duration, photo;
    final double longitude, latitude;
    final boolean demo;

    Place(String id, String category, String name, String description, String address,
          String type, String hours, String cost, String duration, String photo,
          double longitude, double latitude, boolean demo) {
        this.id = id; this.category = category; this.name = name; this.description = description;
        this.address = address; this.type = type; this.hours = hours; this.cost = cost;
        this.duration = duration; this.photo = photo; this.longitude = longitude;
        this.latitude = latitude; this.demo = demo;
    }

    boolean hasCoordinates() {
        return longitude >= -180 && longitude <= 180 && latitude >= -90 && latitude <= 90;
    }

    ItineraryRoute.Stop routeStop() {
        if (demo || !hasCoordinates()) return null;
        // Rescue names saved before import normalization (#219): a stored
        // newline must not make a real coordinate read as missing. The
        // stop carries the one-line form; coordinates are untouched.
        String routeName = name == null ? null
            : name.replaceAll("[\\s\\p{Cc}]+", " ").trim();
        if (routeName == null || routeName.isEmpty()) return null;
        try { return new ItineraryRoute.Stop(id, routeName, longitude, latitude); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    JSONObject json() throws JSONException {
        JSONObject obj = new JSONObject().put("id", id).put("category", category).put("name", name)
            .put("description", description).put("address", address).put("type", type)
            .put("hours", hours).put("cost", cost).put("duration", duration).put("photo", photo).put("demo", demo);
        if (hasCoordinates()) obj.put("longitude", longitude).put("latitude", latitude);
        return obj;
    }

    static Place fromSaved(JSONObject obj) throws JSONException {
        return new Place(obj.getString("id"), obj.getString("category"), obj.getString("name"),
            obj.optString("description"), obj.optString("address"), obj.optString("type"),
            obj.optString("hours"), obj.optString("cost"), obj.optString("duration"), obj.optString("photo"),
            obj.optDouble("longitude", Double.NaN), obj.optDouble("latitude", Double.NaN), obj.optBoolean("demo"));
    }
}
