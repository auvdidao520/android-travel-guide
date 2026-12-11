package com.example.travelguide.itinerary;

import static com.example.travelguide.itinerary.OvsaClient.badPlan;
import static com.example.travelguide.itinerary.OvsaClient.fields;
import static com.example.travelguide.itinerary.OvsaClient.string;
import static com.example.travelguide.itinerary.OvsaClient.text;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Initial drafts from real selected POIs only. Road evidence is not accepted on this API version. */
final class MapDraftWire {
    private static final String CRS = "GCJ-02";

    private MapDraftWire() { }

    static final class Reply {
        final String revision;
        final ItineraryRoute route;
        final List<String> notes;
        Reply(String revision, ItineraryRoute route, List<String> notes) {
            this.revision = revision;
            this.route = route;
            this.notes = Collections.unmodifiableList(notes);
        }
    }

    enum Stage { CREATED, STARTED }

    static final class NativeTask {
        private static final Pattern HEADER = Pattern.compile("(t[0-9]{1,6}) (created|started)");
        final String id;
        final Stage stage;

        private NativeTask(String id, Stage stage) {
            this.id = id;
            this.stage = stage;
        }

        private static NativeTask parse(String value) {
            if (value == null || value.length() > 15) return null;
            Matcher match = HEADER.matcher(value);
            if (!match.matches()) return null;
            return new NativeTask(match.group(1), "created".equals(match.group(2)) ? Stage.CREATED : Stage.STARTED);
        }

        static NativeTask advance(NativeTask current, NativeTask candidate) {
            if (candidate == null) return current;
            if (current == null) return candidate;
            return current.id.equals(candidate.id) && current.stage == Stage.CREATED && candidate.stage == Stage.STARTED
                ? candidate : current;
        }
    }

    static final class Step {
        final Reply reply;
        final int waitMs;
        final NativeTask nativeTask;
        private Step(Reply reply, int waitMs, NativeTask nativeTask) {
            this.reply = reply;
            this.waitMs = waitMs;
            this.nativeTask = nativeTask;
        }
    }

    static Step step(String raw, int status, String retryAfter, String taskHeader, ItineraryRoute selected)
            throws JSONException, OvsaClient.Failure {
        if (status == 200) return new Step(parse(raw, selected), 0, null);
        if (status != 202) throw badPlan();
        JSONObject root = parseObject(raw);
        fields(root, "state");
        if (!"awaiting_reply".equals(root.get("state"))) throw badPlan();
        int seconds = retryAfter != null && retryAfter.matches("[1-9][0-9]?")
            ? Math.min(15, Integer.parseInt(retryAfter)) : 2;
        return new Step(null, seconds * 1_000, NativeTask.parse(taskHeader));
    }

    static String request(ItineraryRoute selected, String goal) throws JSONException {
        JSONArray places = new JSONArray();
        for (ItineraryRoute.Stop stop : selected.stops()) {
            places.put(new JSONObject().put("placeId", stop.id).put("name", stop.name)
                .put("longitude", stop.longitude).put("latitude", stop.latitude));
        }
        return new JSONObject().put("goal", goal).put("coordinateSystem", CRS)
            .put("selectedPlaces", places).toString();
    }

    static Reply parse(String raw, ItineraryRoute selected) throws JSONException, OvsaClient.Failure {
        JSONObject root = parseObject(raw);
        fields(root, "draft");
        JSONObject draft = root.getJSONObject("draft");
        fields(draft, "status", "revision", "coordinateSystem", "stops", "legs", "notes");
        String revision = string(draft.get("revision"));
        if (!"draft".equals(draft.get("status")) || !CRS.equals(draft.get("coordinateSystem"))
                || !text(revision, 128)) throw badPlan();
        JSONArray stops = draft.getJSONArray("stops"), legs = draft.getJSONArray("legs"), notes = draft.getJSONArray("notes");
        if (stops.length() != selected.stops().size() || legs.length() != stops.length() - 1
                || notes.length() > 5) throw badPlan();

        Map<String, ItineraryRoute.Stop> unused = new HashMap<>();
        for (ItineraryRoute.Stop stop : selected.stops()) unused.put(stop.id, stop);
        List<String> order = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        for (int i = 0; i < stops.length(); i++) {
            JSONObject item = stops.getJSONObject(i);
            if (item.has("note")) {
                fields(item, "placeId", "name", "longitude", "latitude", "lockedVisited", "note");
                String note = string(item.get("note"));
                if (!text(note, 180)) throw badPlan();
            } else fields(item, "placeId", "name", "longitude", "latitude", "lockedVisited");
            String id = string(item.get("placeId"));
            ItineraryRoute.Stop local = unused.remove(id);
            if (local == null || !local.name.equals(item.get("name"))
                    || !sameNumber(item.get("longitude"), local.longitude)
                    || !sameNumber(item.get("latitude"), local.latitude)
                    || !Boolean.FALSE.equals(item.get("lockedVisited"))) throw badPlan();
            order.add(id);
        }
        for (int i = 0; i < legs.length(); i++) {
            JSONObject leg = legs.getJSONObject(i);
            fields(leg, "fromPlaceId", "toPlaceId", "mode", "status");
            String mode = string(leg.get("mode")), state = string(leg.get("status"));
            if (!order.get(i).equals(leg.get("fromPlaceId")) || !order.get(i + 1).equals(leg.get("toPlaceId"))
                    || !("walk".equals(mode) || "publicTransit".equals(mode) || "taxi".equals(mode))
                    || !("pending".equals(state) || "unavailable".equals(state))) throw badPlan();
        }
        for (int i = 0; i < notes.length(); i++) {
            String note = string(notes.get(i));
            if (!text(note, 180)) throw badPlan();
            messages.add(note);
        }
        return new Reply(revision, ItineraryRoute.ordered(selected.stops(), order), messages);
    }

    private static JSONObject parseObject(String raw) throws JSONException, OvsaClient.Failure {
        JSONTokener tokens = new JSONTokener(raw);
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw badPlan();
        return (JSONObject) value;
    }

    private static boolean sameNumber(Object value, double local) {
        return value instanceof Number && ((Number) value).doubleValue() == local;
    }
}
