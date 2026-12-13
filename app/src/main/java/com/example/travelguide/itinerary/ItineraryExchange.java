package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** One complete history entry, intentionally independent of account/device identity. */
final class ItineraryExchange {
    static final int MAX_BYTES = 96 * 1024;
    private static final String FORMAT = "android-travel-guide/itinerary";
    private static final int VERSION = 1;
    // Version 2 adds "visited" (stop ids already visited). It is written only
    // when a trip has visit marks, so unmarked exports stay version 1 and old
    // version-1 files still import; an old app rejects version 2 as an
    // unsupported version instead of silently dropping the progress (#132).
    private static final int VERSION_WITH_VISITS = 2;
    // Version 3 adds "days" (the saved day layout: name, optional date and
    // stop ids per day, same shape ItineraryDays stores) plus "visited"
    // (possibly empty). It is written only for a trip with a saved layout —
    // multi-day or a customised single day — so plain single-day exports
    // stay version 1/2, old files still import, and an old app rejects
    // version 3 instead of silently dropping the layout (#35).
    private static final int VERSION_WITH_DAYS = 3;
    private static final long MAX_DATE = 253402300799999L; // 9999-12-31
    private static final String[] FIELDS = {
        "format", "version", "title", "preferences", "snapshot", "demo", "createdAt", "routeEdited", "stops"
    };
    private static final String[] FIELDS_WITH_VISITS = {
        "format", "version", "title", "preferences", "snapshot", "demo", "createdAt", "routeEdited", "stops",
        "visited"
    };
    private static final String[] FIELDS_WITH_DAYS = {
        "format", "version", "title", "preferences", "snapshot", "demo", "createdAt", "routeEdited", "stops",
        "visited", "days"
    };
    private static final String[] STOP_FIELDS = {"id", "name", "lon", "lat"};
    private static final String[] DAY_FIELDS = {"name", "date", "stops"};

    private ItineraryExchange() {}

    enum Problem { TOO_LARGE, INVALID, VERSION }

    static final class BadFile extends IOException {
        final Problem problem;
        BadFile(Problem problem) { super(problem.name()); this.problem = problem; }
    }

    static final class Trip {
        final String title, preferences, snapshot;
        final boolean demo, routeEdited;
        final long createdAt;
        final ItineraryRoute route;
        /** Stop ids already visited; empty for version-1 files and unmarked trips. */
        final Set<String> visited;
        /**
         * Saved day layout, or null when the trip has none (the untouched
         * default single day is no layout, exactly as in the store).
         */
        final ItineraryDays days;

        Trip(String title, String preferences, String snapshot, boolean demo, long createdAt,
                boolean routeEdited, ItineraryRoute route) throws BadFile {
            this(title, preferences, snapshot, demo, createdAt, routeEdited, route, Set.of(), null);
        }

        Trip(String title, String preferences, String snapshot, boolean demo, long createdAt,
                boolean routeEdited, ItineraryRoute route, Collection<String> visited) throws BadFile {
            this(title, preferences, snapshot, demo, createdAt, routeEdited, route, visited, null);
        }

        Trip(String title, String preferences, String snapshot, boolean demo, long createdAt,
                boolean routeEdited, ItineraryRoute route, Collection<String> visited,
                ItineraryDays days) throws BadFile {
            this.title = validText(title, 500, false);
            this.preferences = validText(preferences, 500, true);
            this.snapshot = validText(snapshot, 10_000, false);
            if (createdAt <= 0 || createdAt > MAX_DATE || (demo && route != null)
                    || (routeEdited && route == null)) throw new BadFile(Problem.INVALID);
            if (route != null) for (ItineraryRoute.Stop stop : route.stops()) {
                validText(stop.id, 128, false);
                validText(stop.name, 160, false);
            }
            if (visited == null || (route == null && !visited.isEmpty())) {
                throw new BadFile(Problem.INVALID);
            }
            // Keep route order so encoding is canonical regardless of caller order.
            Set<String> marks = new LinkedHashSet<>();
            if (route != null) for (ItineraryRoute.Stop stop : route.stops()) {
                if (visited.contains(stop.id)) marks.add(stop.id);
            }
            if (marks.size() != visited.size()) throw new BadFile(Problem.INVALID);
            this.visited = Collections.unmodifiableSet(marks);
            // Re-parse against this route: a layout built for another route
            // (or naming stops this route lacks) must not travel. The
            // untouched default single day normalises to no layout, so it
            // neither upgrades the file version nor freezes route edits on
            // import.
            if (days == null) {
                this.days = null;
            } else {
                if (route == null) throw new BadFile(Problem.INVALID);
                ItineraryDays checked = ItineraryDays.parse(days.json(), route);
                if (checked == null) throw new BadFile(Problem.INVALID);
                this.days = checked.storedJson(route) == null ? null : checked;
            }
            this.demo = demo;
            this.createdAt = createdAt;
            this.routeEdited = routeEdited;
            this.route = route;
        }
    }

    static byte[] encode(Trip trip) throws BadFile {
        try {
            Object stops = trip.route == null ? JSONObject.NULL : new JSONArray(trip.route.toJson());
            boolean marked = !trip.visited.isEmpty();
            boolean scheduled = trip.days != null;
            JSONObject json = new JSONObject().put("format", FORMAT)
                .put("version", scheduled ? VERSION_WITH_DAYS : marked ? VERSION_WITH_VISITS : VERSION)
                .put("title", trip.title).put("preferences", trip.preferences).put("snapshot", trip.snapshot)
                .put("demo", trip.demo).put("createdAt", trip.createdAt)
                .put("routeEdited", trip.routeEdited).put("stops", stops);
            if (marked || scheduled) json.put("visited", new JSONArray(trip.visited));
            if (scheduled) json.put("days", new JSONArray(trip.days.json()));
            ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(json.toString()));
            if (bytes.remaining() > MAX_BYTES) throw new BadFile(Problem.TOO_LARGE);
            byte[] payload = new byte[bytes.remaining()];
            bytes.get(payload);
            return payload;
        } catch (JSONException | CharacterCodingException invalid) {
            throw new BadFile(Problem.INVALID);
        }
    }

    /**
     * Read a whole itinerary file and close the stream, distinguishing
     * a read failure from a cleanup failure (#474, as note import
     * does since #399). {@link #read} only returns after consuming
     * the stream to EOF and validating the payload, so a provider
     * that then throws from {@code close()} has not invalidated
     * anything: the trip stands and the caller may save it. A read
     * failure still propagates as-is (the close error, if any, never
     * masks it), and nothing is saved.
     */
    static Trip readAndClose(InputStream input) throws IOException {
        Trip trip;
        try {
            trip = read(input);
        } catch (IOException | RuntimeException readFailure) {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException | RuntimeException cleanup) {
                    readFailure.addSuppressed(cleanup);
                }
            }
            throw readFailure;
        }
        try {
            input.close();
        } catch (IOException | RuntimeException cleanupAfterCompleteRead) {
            // Fully read and validated; closing is cleanup only and
            // must not turn a good import into a reported failure.
        }
        return trip;
    }

    static Trip read(InputStream input) throws IOException {
        // No stream at all (#764): openInputStream() returns null
        // when the document provider crashed, so zero bytes were
        // read and the file was never judged. That is an unreadable
        // file the user can retry, not an invalid one; only content
        // actually read and failing validation is BadFile.
        if (input == null) throw new IOException("No input stream");
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int len;
        // Read at most one byte beyond the cap, even from a provider that cannot report file size.
        while ((len = input.read(buffer, 0, Math.min(buffer.length, MAX_BYTES + 1 - data.size()))) != -1) {
            if (len == 0) {
                int next = input.read();
                if (next == -1) break;
                data.write(next);
            } else data.write(buffer, 0, len);
            if (data.size() > MAX_BYTES) throw new BadFile(Problem.TOO_LARGE);
        }
        return decode(data.toByteArray());
    }

    static Trip decode(byte[] bytes) throws BadFile {
        if (bytes == null) throw new BadFile(Problem.INVALID);
        if (bytes.length > MAX_BYTES) throw new BadFile(Problem.TOO_LARGE);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            // This exchange has only one object and one flat station list. Reject unexpectedly
            // deep files before the recursive JSON parser so malformed input cannot exhaust its stack.
            int fields = countFields(text);
            if (fields < 0) throw new BadFile(Problem.INVALID);
            JSONTokener token = new JSONTokener(text);
            Object value = token.nextValue();
            if (!(value instanceof JSONObject) || token.nextClean() != 0) throw new BadFile(Problem.INVALID);
            JSONObject json = (JSONObject) value;
            if (!FORMAT.equals(json.get("format"))) throw new BadFile(Problem.INVALID);
            long version = integer(json.get("version"));
            if (version != VERSION && version != VERSION_WITH_VISITS && version != VERSION_WITH_DAYS)
                throw new BadFile(Problem.VERSION);
            boolean marked = version == VERSION_WITH_VISITS;
            boolean scheduled = version == VERSION_WITH_DAYS;
            // Reject extra payload instead of losing data from a foreign or extended file.
            String[] expectedFields = scheduled ? FIELDS_WITH_DAYS : marked ? FIELDS_WITH_VISITS : FIELDS;
            if (!exactFields(json, expectedFields)) throw new BadFile(Problem.VERSION);
            ItineraryRoute route = parseStops(json.get("stops"));
            Set<String> visited = marked || scheduled
                ? parseVisited(json.get("visited"), route, scheduled) : Set.of();
            ItineraryDays days = scheduled ? parseDays(json.get("days"), route) : null;
            int expected = expectedFields.length
                + (route == null ? 0 : route.stops().size() * STOP_FIELDS.length)
                + (days == null ? 0 : days.days.size() * DAY_FIELDS.length);
            if (fields != expected) throw new BadFile(Problem.INVALID); // No duplicated fields.
            return new Trip(string(json.get("title")), string(json.get("preferences")),
                string(json.get("snapshot")), bool(json.get("demo")), integer(json.get("createdAt")),
                bool(json.get("routeEdited")), route, visited, days);
        } catch (JSONException | CharacterCodingException invalid) {
            throw new BadFile(Problem.INVALID);
        }
    }

    private static ItineraryRoute parseStops(Object value) throws BadFile, JSONException {
        if (value == JSONObject.NULL) return null;
        if (!(value instanceof JSONArray)) throw new BadFile(Problem.INVALID);
        JSONArray stops = (JSONArray) value;
        if (stops.length() < 1 || stops.length() > 3) throw new BadFile(Problem.INVALID);
        for (int i = 0; i < stops.length(); i++) {
            JSONObject stop = stops.getJSONObject(i);
            if (!exactFields(stop, STOP_FIELDS)) throw new BadFile(Problem.VERSION);
            validText(string(stop.get("id")), 128, false);
            validText(string(stop.get("name")), 160, false);
        }
        ItineraryRoute route = ItineraryRoute.parse(stops.toString());
        if (route == null) throw new BadFile(Problem.INVALID);
        return route;
    }

    private static Set<String> parseVisited(Object value, ItineraryRoute route, boolean allowEmpty)
            throws BadFile, JSONException {
        // Version 2 is only written for marked trips, so an empty visited list
        // is not a file that version produces; version 3 always carries the
        // field, empty when nothing is marked yet. Route-less is never valid.
        if (route == null || !(value instanceof JSONArray)) throw new BadFile(Problem.INVALID);
        JSONArray ids = (JSONArray) value;
        if (ids.length() < (allowEmpty ? 0 : 1) || ids.length() > route.stops().size())
            throw new BadFile(Problem.INVALID);
        Set<String> visited = new LinkedHashSet<>();
        for (int i = 0; i < ids.length(); i++) {
            String id = string(ids.get(i));
            validText(id, 128, false);
            if (!visited.add(id)) throw new BadFile(Problem.INVALID); // No duplicated marks.
        }
        // Trip re-checks that every mark names a stop on the route.
        return visited;
    }

    private static ItineraryDays parseDays(Object value, ItineraryRoute route) throws BadFile, JSONException {
        // A layout only partitions an existing route; route-less or demo
        // files never carry one.
        if (route == null || !(value instanceof JSONArray)) throw new BadFile(Problem.INVALID);
        JSONArray days = (JSONArray) value;
        if (days.length() < 1 || days.length() > ItineraryDays.MAX_DAYS) throw new BadFile(Problem.INVALID);
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.getJSONObject(i);
            if (!exactFields(day, DAY_FIELDS)) throw new BadFile(Problem.VERSION);
            validText(string(day.get("name")), ItineraryDays.MAX_NAME, false);
            Object date = day.get("date");
            if (date != JSONObject.NULL) validText(string(date), 10, false);
            if (!(day.get("stops") instanceof JSONArray)) throw new BadFile(Problem.INVALID);
            JSONArray ids = day.getJSONArray("stops");
            if (ids.length() > route.stops().size()) throw new BadFile(Problem.INVALID);
            for (int j = 0; j < ids.length(); j++) validText(string(ids.get(j)), 128, false);
        }
        // ItineraryDays.parse enforces the partition itself: every route stop
        // exactly once, in route order within its day, dates strictly
        // increasing, names/dates in range. Anything else is a bad file.
        ItineraryDays parsed = ItineraryDays.parse(days.toString(), route);
        if (parsed == null) throw new BadFile(Problem.INVALID);
        return parsed;
    }

    private static boolean exactFields(JSONObject value, String[] keys) {
        if (value.length() != keys.length) return false;
        for (String key : keys) if (!value.has(key)) return false;
        return true;
    }

    private static long integer(Object value) throws BadFile {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw new BadFile(Problem.INVALID);
        return ((Number) value).longValue();
    }

    private static boolean bool(Object value) throws BadFile {
        if (!(value instanceof Boolean)) throw new BadFile(Problem.INVALID);
        return (Boolean) value;
    }

    private static String string(Object value) throws BadFile {
        if (!(value instanceof String)) throw new BadFile(Problem.INVALID);
        return (String) value;
    }

    private static String validText(String value, int limit, boolean allowEmpty) throws BadFile {
        if (value == null || value.length() > limit || (!allowEmpty && value.trim().isEmpty())) {
            throw new BadFile(Problem.INVALID);
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i))) {
                    throw new BadFile(Problem.INVALID);
                }
            } else if (Character.isLowSurrogate(c) || c == 0) throw new BadFile(Problem.INVALID);
        }
        return value;
    }

    private static int countFields(String text) {
        boolean quoted = false;
        int depth = 0, fields = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '\\') {
                    if (++i == text.length()) return -1;
                    char escaped = text.charAt(i);
                    if ("\"\\/bfnrtu".indexOf(escaped) < 0) return -1;
                    if (escaped == 'u') {
                        for (int digit = 0; digit < 4; digit++) {
                            if (++i == text.length() || "0123456789abcdefABCDEF".indexOf(text.charAt(i)) < 0)
                                return -1;
                        }
                    }
                } else if (c == '"') quoted = false;
                else if (c < 32) return -1;
            } else if (c == '"') quoted = true;
            else if (c == '{' || c == '[') {
                if (++depth > 5) return -1; // Includes room to recognize a future "days" payload.
            } else if (c == '}' || c == ']') {
                if (--depth < 0) return -1;
            } else if (c == ':') fields++;
            else if ("0123456789+-.Ee,truefalsn \t\r\n".indexOf(c) < 0) return -1;
        }
        return depth == 0 && !quoted ? fields : -1;
    }
}
