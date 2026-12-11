package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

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
        System.out.println("PASS_ITINERARY_EXCHANGE " + checked + " assertions");
    }
}
