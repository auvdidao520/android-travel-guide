package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class ItineraryExchangeHostTest {
    private static int checked;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checked++;
    }

    private static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static String text(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }
    private static JSONObject json(byte[] bytes) throws Exception { return new JSONObject(text(bytes)); }

    private static void fails(ItineraryExchange.Problem expected, byte[] payload) throws Exception {
        try {
            ItineraryExchange.decode(payload);
            throw new AssertionError("expected " + expected);
        } catch (ItineraryExchange.BadFile bad) { check(bad.problem == expected, "problem: " + bad.problem); }
    }

    public static void main(String[] args) throws Exception {
        var a = new ItineraryRoute.Stop("A", "西湖🏞", 120.15123, 30.25234);
        var b = new ItineraryRoute.Stop("B", "灵隐寺", 120.10345, 30.21456);
        var c = new ItineraryRoute.Stop("C", "收藏地点", 120.12, 30.27);
        var route = ItineraryRoute.ordered(List.of(a,b,c), List.of("B","C","A"));
        String snapshot = "09:00 西湖\n原句：\"慢慢走\" [示例] {地点} \\";
        byte[] full = ItineraryExchange.encode(new ItineraryExchange.Trip("步行🚶", "慢一点", snapshot, false,
            1796896959000L, true, route));
        var trip = ItineraryExchange.read(new ByteArrayInputStream(full));
        check(trip.title.equals("步行🚶") && trip.preferences.equals("慢一点") && trip.snapshot.equals(snapshot), "fields");
        check(trip.createdAt == 1796896959000L && trip.routeEdited && !trip.demo, "original date and flags");
        check(trip.route.stops().size() == 3 && trip.route.stops().get(1).id.equals("C")
            && trip.route.stops().get(2).name.equals("西湖🏞")
            && trip.route.stops().get(2).longitude == 120.15123 && trip.route.stops().get(0).latitude == 30.21456, "route");
        check(Arrays.equals(full, ItineraryExchange.encode(trip)), "canonical lossless");
        check(ItineraryExchange.decode(utf8("\uFEFF" + text(full))).snapshot.equals(snapshot), "common editor UTF-8 BOM");
        check(ItineraryExchange.decode(utf8(text(full) + " \t\r\n")).snapshot.equals(snapshot), "JSON whitespace");
        var old = ItineraryExchange.decode(ItineraryExchange.encode(
            new ItineraryExchange.Trip("旧历史", "", "原始文字", false, 1234L, false, null)));
        check(old.route == null && !old.demo && old.snapshot.equals("原始文字"), "old text-only history");
        var demo = ItineraryExchange.decode(ItineraryExchange.encode(
            new ItineraryExchange.Trip("本地示例", "", "原示例", true, 321L, false, null)));
        check(demo.demo && demo.route == null, "example remains text-only");

        // Issue #132: visit progress must survive export/import, not just the plan.
        var dayRoute = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));
        byte[] marked = ItineraryExchange.encode(new ItineraryExchange.Trip("单日", "慢一点", snapshot, false,
            1796896959000L, false, dayRoute, Set.of("A")));
        var markedTrip = ItineraryExchange.decode(marked);
        check(markedTrip.visited.equals(Set.of("A")), "visited marks round-trip");
        var progress = new ItineraryVisitProgress(markedTrip.route, markedTrip.visited);
        check(progress.visited == 1 && progress.next == markedTrip.route.stops().get(1),
            "imported copy keeps 1/3 progress and next stop");
        check(Arrays.equals(marked, ItineraryExchange.encode(markedTrip)), "marked canonical lossless");
        check(json(marked).getInt("version") == 2, "marked export is format version 2");
        // Unmarked exports stay version 1, and a literal pre-#132 version-1 file
        // (no visited field) still imports with empty progress.
        check(json(full).getInt("version") == 1 && !json(full).has("visited"),
            "unmarked export stays version 1");
        check(trip.visited.isEmpty(), "version 1 import has no visit marks");
        String legacyFile = "{\"format\":\"android-travel-guide/itinerary\",\"version\":1,"
            + "\"title\":\"旧导出\",\"preferences\":\"\",\"snapshot\":\"09:00 西湖\",\"demo\":false,"
            + "\"createdAt\":1234,\"routeEdited\":false,\"stops\":["
            + "{\"id\":\"A\",\"name\":\"西湖\",\"lon\":120.15,\"lat\":30.25},"
            + "{\"id\":\"B\",\"name\":\"灵隐寺\",\"lon\":120.10,\"lat\":30.21}]}";
        var legacy = ItineraryExchange.decode(utf8(legacyFile));
        check(legacy.route.stops().size() == 2 && legacy.visited.isEmpty(),
            "old version 1 file imports unchanged");
        // Malformed or foreign visited payloads are rejected, never silently dropped.
        fails(ItineraryExchange.Problem.VERSION,
            utf8(json(full).put("visited", new JSONArray().put("B")).toString()));
        fails(ItineraryExchange.Problem.VERSION, utf8(json(marked).put("version", 4).toString()));
        fails(ItineraryExchange.Problem.INVALID,
            utf8(json(marked).put("visited", new JSONArray()).toString()));
        fails(ItineraryExchange.Problem.INVALID,
            utf8(json(marked).put("visited", new JSONArray().put("missing")).toString()));
        fails(ItineraryExchange.Problem.INVALID,
            utf8(json(marked).put("visited", new JSONArray().put("A").put("A")).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(marked).put("visited", "A").toString()));
        fails(ItineraryExchange.Problem.INVALID,
            utf8(json(marked).put("stops", JSONObject.NULL).toString()));

        // Issue #35: a day-scheduled trip exports whole (version 3) instead of
        // being refused, keeping the day layout and visit progress together.
        var layout = ItineraryDays.initial(dayRoute)
            .rename(0, "抵达日", java.time.LocalDate.of(2030, 1, 1), dayRoute)
            .add("次日", java.time.LocalDate.of(2030, 1, 2), dayRoute)
            .move("B", 1, dayRoute).move("C", 1, dayRoute);
        byte[] multi = ItineraryExchange.encode(new ItineraryExchange.Trip("多日", "慢一点", snapshot, false,
            1796896959000L, false, dayRoute, Set.of("A"), layout));
        var multiTrip = ItineraryExchange.decode(multi);
        check(json(multi).getInt("version") == 3, "day-scheduled export is format version 3");
        check(multiTrip.days != null && multiTrip.days.json().equals(layout.json()),
            "day layout round-trips whole");
        check(multiTrip.days.dayOf("A") == 0 && multiTrip.days.dayOf("C") == 1
            && multiTrip.days.days.get(1).date.toString().equals("2030-01-02")
            && multiTrip.days.days.get(0).name.equals("抵达日"), "day names, dates and stop partition kept");
        check(multiTrip.visited.equals(Set.of("A")), "multi-day export keeps visit progress");
        check(Arrays.equals(multi, ItineraryExchange.encode(multiTrip)), "multi-day canonical lossless");
        // No visit marks yet: still version 3, visited present but empty.
        byte[] multiUnmarked = ItineraryExchange.encode(new ItineraryExchange.Trip("多日", "", snapshot, false,
            1796896959000L, false, dayRoute, Set.of(), layout));
        var multiUnmarkedTrip = ItineraryExchange.decode(multiUnmarked);
        check(json(multiUnmarked).getInt("version") == 3 && multiUnmarkedTrip.visited.isEmpty()
            && multiUnmarkedTrip.days.json().equals(layout.json()), "unmarked multi-day round-trips");
        // A custom single day (named/dated) is a saved layout too and must not
        // be flattened to version 1.
        var customDay = ItineraryDays.initial(dayRoute)
            .rename(0, "西湖日", java.time.LocalDate.of(2030, 1, 1), dayRoute);
        var customTrip = ItineraryExchange.decode(ItineraryExchange.encode(
            new ItineraryExchange.Trip("单日自定义", "", snapshot, false, 1796896959000L, false,
                dayRoute, Set.of(), customDay)));
        check(customTrip.days != null && customTrip.days.json().equals(customDay.json()),
            "custom single-day layout round-trips");
        // The untouched default single day is no layout at all: it stays
        // version 1/2 and imports without a schedule, exactly as before.
        byte[] untouched = ItineraryExchange.encode(new ItineraryExchange.Trip("单日", "", snapshot, false,
            1796896959000L, false, dayRoute, Set.of(), ItineraryDays.initial(dayRoute)));
        check(json(untouched).getInt("version") == 1
            && ItineraryExchange.decode(untouched).days == null,
            "default single day stays version 1 with no layout");
        check(trip.days == null && markedTrip.days == null && legacy.days == null,
            "version 1/2 imports carry no day layout");
        // Malformed day payloads are rejected whole, never partially imported.
        fails(ItineraryExchange.Problem.VERSION, utf8(json(multi).put("version", 4).toString()));
        JSONObject noDays = json(multi); noDays.remove("days");
        fails(ItineraryExchange.Problem.VERSION, utf8(noDays.toString()));
        JSONObject missingStop = json(multi);
        missingStop.getJSONArray("days").getJSONObject(1).put("stops", new JSONArray().put("B"));
        fails(ItineraryExchange.Problem.INVALID, utf8(missingStop.toString()));
        JSONObject duplicateStop = json(multi);
        duplicateStop.getJSONArray("days").getJSONObject(1).getJSONArray("stops").put("A");
        fails(ItineraryExchange.Problem.INVALID, utf8(duplicateStop.toString()));
        JSONObject unknownStop = json(multi);
        unknownStop.getJSONArray("days").getJSONObject(1).put("stops",
            new JSONArray().put("B").put("missing"));
        fails(ItineraryExchange.Problem.INVALID, utf8(unknownStop.toString()));
        JSONObject reversedDates = json(multi);
        reversedDates.getJSONArray("days").getJSONObject(1).put("date", "2029-12-31");
        fails(ItineraryExchange.Problem.INVALID, utf8(reversedDates.toString()));
        JSONObject badDate = json(multi);
        badDate.getJSONArray("days").getJSONObject(1).put("date", "2030-13-02");
        fails(ItineraryExchange.Problem.INVALID, utf8(badDate.toString()));
        JSONObject extraDayField = json(multi);
        extraDayField.getJSONArray("days").getJSONObject(0).put("note", "x");
        fails(ItineraryExchange.Problem.VERSION, utf8(extraDayField.toString()));
        JSONObject tooManyDays = json(multi);
        JSONArray manyDays = tooManyDays.getJSONArray("days");
        while (manyDays.length() <= ItineraryDays.MAX_DAYS)
            manyDays.put(new JSONObject().put("name", "空日").put("date", JSONObject.NULL)
                .put("stops", new JSONArray()));
        fails(ItineraryExchange.Problem.INVALID, utf8(tooManyDays.toString()));
        fails(ItineraryExchange.Problem.INVALID,
            utf8(json(multi).put("stops", JSONObject.NULL).toString()));
        fails(ItineraryExchange.Problem.INVALID,
            utf8(json(multi).put("visited", new JSONArray().put("missing")).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(multi).put("days", "x").toString()));

        fails(ItineraryExchange.Problem.INVALID, new byte[]{(byte)0xC0, (byte)0xAF});
        fails(ItineraryExchange.Problem.INVALID, utf8(text(full) + "{}"));
        fails(ItineraryExchange.Problem.INVALID, utf8("[".repeat(16000) + "]".repeat(16000)));
        fails(ItineraryExchange.Problem.INVALID, utf8("{/*\"*/" + "[".repeat(8000) + "/*\"*/}"));
        fails(ItineraryExchange.Problem.INVALID, utf8(text(full).replaceFirst("\\{", "{\"title\":\"duplicate\",")));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("routeEdited", "true").toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("createdAt", -1).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("title", "a".repeat(501)).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("snapshot", "天".repeat(10_001)).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("snapshot", "bad\u0000").toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("demo", true).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("stops", JSONObject.NULL).toString()));
        fails(ItineraryExchange.Problem.VERSION, utf8(json(full).put("version", 2).toString()));
        fails(ItineraryExchange.Problem.VERSION, utf8(json(full).put("days", new JSONArray().put(new JSONObject())).toString()));
        fails(ItineraryExchange.Problem.INVALID, utf8(json(full).put("format", "not-an-itinerary").toString()));
        JSONObject duplicate = json(full);
        JSONArray stops = duplicate.getJSONArray("stops");
        stops.getJSONObject(1).put("id", stops.getJSONObject(0).getString("id"));
        fails(ItineraryExchange.Problem.INVALID, utf8(duplicate.toString()));
        JSONObject coordinates = json(full);
        coordinates.getJSONArray("stops").getJSONObject(0).put("lat", 90.01);
        fails(ItineraryExchange.Problem.INVALID, utf8(coordinates.toString()));
        JSONObject numeric = json(full);
        numeric.getJSONArray("stops").getJSONObject(0).put("lat", "30.25");
        fails(ItineraryExchange.Problem.INVALID, utf8(numeric.toString()));
        JSONObject extra = json(full);
        extra.getJSONArray("stops").getJSONObject(0).put("day", 2);
        fails(ItineraryExchange.Problem.VERSION, utf8(extra.toString()));
        JSONObject tooMany = json(full);
        tooMany.getJSONArray("stops").put(tooMany.getJSONArray("stops").getJSONObject(0));
        fails(ItineraryExchange.Problem.INVALID, utf8(tooMany.toString()));
        byte[] exact = Arrays.copyOf(full, ItineraryExchange.MAX_BYTES);
        Arrays.fill(exact, full.length, exact.length, (byte) ' ');
        check(ItineraryExchange.read(new ByteArrayInputStream(exact)).routeEdited, "exact size accepted");
        fails(ItineraryExchange.Problem.TOO_LARGE, new byte[ItineraryExchange.MAX_BYTES + 1]);
        int[] read = {0};
        InputStream longInput = new InputStream() {
            @Override public int read() { read[0]++; return ' '; }
            @Override public int read(byte[] target, int pos, int len) {
                Arrays.fill(target, pos, pos + len, (byte)' ');
                read[0] += len;
                return len;
            }
        };
        try {
            ItineraryExchange.read(longInput);
            throw new AssertionError("oversized file not rejected");
        } catch (ItineraryExchange.BadFile bad) {
            check(bad.problem == ItineraryExchange.Problem.TOO_LARGE && read[0] == ItineraryExchange.MAX_BYTES + 1,
                "oversized stream read stops after one extra byte");
        }
        // Issue #474: a provider stream that delivers the whole valid
        // file and then throws only from close() must not lose the
        // import; the payload was read to EOF and validated.
        InputStream closeFails = new ByteArrayInputStream(full) {
            @Override public void close() throws java.io.IOException {
                throw new java.io.IOException("close failed");
            }
        };
        check(ItineraryExchange.readAndClose(closeFails).title.equals("步行🚶"),
            "issue 474: close failure after complete read keeps the trip");
        // A genuinely invalid file still fails as invalid even when
        // close() also throws; cleanup never masks the read failure.
        InputStream invalidCloseFails = new ByteArrayInputStream(utf8("{}")) {
            @Override public void close() throws java.io.IOException {
                throw new java.io.IOException("close failed");
            }
        };
        try {
            ItineraryExchange.readAndClose(invalidCloseFails);
            throw new AssertionError("invalid file accepted");
        } catch (ItineraryExchange.BadFile bad) {
            check(bad.problem == ItineraryExchange.Problem.INVALID,
                "issue 474: invalid file still invalid when close fails");
        }
        // Issue #764: openInputStream() may return null when the
        // provider crashed; zero bytes were read, so this is a read
        // failure (retry the same file), never an invalid file.
        try {
            ItineraryExchange.readAndClose(null);
            throw new AssertionError("null stream accepted");
        } catch (ItineraryExchange.BadFile bad) {
            throw new AssertionError("null stream misreported as bad file: " + bad.problem);
        } catch (java.io.IOException unreadable) {
            check(true, "issue 764: null stream is unreadable, not invalid");
        }
        System.out.println("PASS_ITINERARY_EXCHANGE " + checked + " assertions");
    }
}
