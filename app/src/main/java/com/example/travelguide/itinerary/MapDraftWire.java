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

/**
 * Map drafts from real selected POIs only. A leg may carry trusted road evidence
 * ({@code status:"ready"} with geometry and duration, per the server contract in
 * {@code server/plan-trip-contract.mjs}); it is validated and retained on the reply
 * so the UI can show the recommended mode and travel time. Drawing the geometry on
 * the map is not part of this branch yet.
 */
final class MapDraftWire {
    private static final int MAX_NOTE_CODE_POINTS = 180;
    private static final String CRS = "GCJ-02";
    private static final int MAX_GEOMETRY_POINTS = 20_000;

    private MapDraftWire() { }

    /** One leg between consecutive stops, in route order. */
    static final class Leg {
        final String mode;   // walk / publicTransit / taxi
        final String status; // pending / unavailable / ready
        /** [longitude, latitude] pairs; non-null only when {@code status} is ready. */
        final List<double[]> geometry;
        /** Positive only when {@code status} is ready. */
        final long durationSeconds;

        Leg(String mode, String status, List<double[]> geometry, long durationSeconds) {
            this.mode = mode;
            this.status = status;
            this.geometry = geometry == null ? null : Collections.unmodifiableList(geometry);
            this.durationSeconds = durationSeconds;
        }
    }

    static final class Reply {
        final String revision;
        final ItineraryRoute route;
        final List<String> notes;
        /** Per-stop note aligned with {@code route.stops()}; null where the draft gave none. */
        final List<String> stopNotes;
        /** Legs aligned between consecutive stops: {@code legs.get(i)} leads to stop {@code i + 1}. */
        final List<Leg> legs;

        Reply(String revision, ItineraryRoute route, List<String> notes,
                List<String> stopNotes, List<Leg> legs) {
            this.revision = revision;
            this.route = route;
            this.notes = Collections.unmodifiableList(notes);
            this.stopNotes = Collections.unmodifiableList(stopNotes);
            this.legs = Collections.unmodifiableList(legs);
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
        return step(raw, status, retryAfter, taskHeader, 0, selected);
    }

    static Step step(String raw, int status, String retryAfter, String taskHeader,
                     long responseDateMs, ItineraryRoute selected)
            throws JSONException, OvsaClient.Failure {
        if (status == 200) return new Step(parse(raw, selected), 0, null);
        if (status != 202) throw badPlan();
        try {
            JSONObject root = parseObject(raw);
            fields(root, "state");
            if (!"awaiting_reply".equals(root.get("state"))) throw badPlan();
        } catch (JSONException | OvsaClient.Failure unreadable) {
            // The 202 itself says the accepted ticket is not done; the
            // waiting body only confirms it. A truncated or otherwise
            // unreadable waiting body is still awaiting, never a
            // terminal invalid reply (#480, mirroring #168 for the
            // legacy receipt): the caller repolls the same receipt
            // until the deadline. Explicit failure/cancellation
            // arrive as non-202 statuses, and a damaged final 200
            // draft above stays terminal.
        }
        // A date-form Retry-After is measured from this response's
        // own Date (#633): with the phone clock ahead of the
        // gateway the advertised date looked already past and the
        // still-processing ticket was re-polled after the 2 s
        // default instead of the advertised wait. No Date header
        // (0) keeps the phone-clock fallback, and the 15 s cap in
        // retryAfterMs still applies.
        int waitMs = OvsaClient.retryAfterMs(retryAfter, responseDateMs, System.currentTimeMillis());
        return new Step(null, waitMs > 0 ? waitMs : 2_000, NativeTask.parse(taskHeader));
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
        List<String> stopNotes = new ArrayList<>();
        for (int i = 0; i < stops.length(); i++) {
            JSONObject item = stops.getJSONObject(i);
            String note = null;
            if (item.has("note")) {
                fields(item, "placeId", "name", "longitude", "latitude", "lockedVisited", "note");
                note = string(item.get("note"));
                if (!noteText(note)) throw badPlan();
            } else fields(item, "placeId", "name", "longitude", "latitude", "lockedVisited");
            String id = string(item.get("placeId"));
            ItineraryRoute.Stop local = unused.remove(id);
            if (local == null || !local.name.equals(item.get("name"))
                    || !sameNumber(item.get("longitude"), local.longitude)
                    || !sameNumber(item.get("latitude"), local.latitude)
                    || !Boolean.FALSE.equals(item.get("lockedVisited"))) throw badPlan();
            order.add(id);
            stopNotes.add(note);
        }
        List<Leg> parsedLegs = new ArrayList<>();
        for (int i = 0; i < legs.length(); i++) {
            JSONObject leg = legs.getJSONObject(i);
            String state = leg.has("status") ? string(leg.get("status")) : null;
            boolean ready = "ready".equals(state);
            if (ready) fields(leg, "fromPlaceId", "toPlaceId", "mode", "status", "geometry", "durationSeconds");
            else fields(leg, "fromPlaceId", "toPlaceId", "mode", "status");
            String mode = string(leg.get("mode"));
            if (!order.get(i).equals(leg.get("fromPlaceId")) || !order.get(i + 1).equals(leg.get("toPlaceId"))
                    || !("walk".equals(mode) || "publicTransit".equals(mode) || "taxi".equals(mode))
                    || !(ready || "pending".equals(state) || "unavailable".equals(state))) throw badPlan();
            parsedLegs.add(ready
                ? new Leg(mode, state, geometry(leg.getJSONArray("geometry")), durationSeconds(leg.get("durationSeconds")))
                : new Leg(mode, state, null, 0));
        }
        for (int i = 0; i < notes.length(); i++) {
            String note = string(notes.get(i));
            if (!noteText(note)) throw badPlan();
            messages.add(note);
        }
        return new Reply(revision, ItineraryRoute.ordered(selected.stops(), order), messages,
            stopNotes, parsedLegs);
    }

    static boolean noteLengthAllowed(String note) {
        // Match the published plan_trip JSON Schema maxLength for notes.
        return note.codePointCount(0, note.length()) <= MAX_NOTE_CODE_POINTS;
    }

    private static boolean noteText(String note) {
        return text(note, MAX_NOTE_CODE_POINTS * 2) && noteLengthAllowed(note);
    }

    /** Server contract: 2..20000 [longitude, latitude] points within valid ranges. */
    private static List<double[]> geometry(JSONArray raw) throws JSONException, OvsaClient.Failure {
        if (raw.length() < 2 || raw.length() > MAX_GEOMETRY_POINTS) throw badPlan();
        List<double[]> points = new ArrayList<>(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            if (!(raw.get(i) instanceof JSONArray point) || point.length() != 2) throw badPlan();
            double longitude = coordinate(point.get(0), 180), latitude = coordinate(point.get(1), 90);
            points.add(new double[]{longitude, latitude});
        }
        return points;
    }

    private static double coordinate(Object value, double limit) throws OvsaClient.Failure {
        if (!(value instanceof Number)) throw badPlan();
        double number = ((Number) value).doubleValue();
        if (!Double.isFinite(number) || number < -limit || number > limit) throw badPlan();
        return number;
    }

    /** Server contract: a positive safe integer number of seconds. */
    private static long durationSeconds(Object value) throws OvsaClient.Failure {
        if (!(value instanceof Number)) throw badPlan();
        double number = ((Number) value).doubleValue();
        long seconds = ((Number) value).longValue();
        if (seconds <= 0 || number != seconds) throw badPlan();
        return seconds;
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
