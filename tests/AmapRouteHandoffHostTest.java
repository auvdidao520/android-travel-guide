package com.example.travelguide.itinerary;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class AmapRouteHandoffHostTest {
    private static final double LON = 120.15358, LAT = 30.28746;
    private static final String NAME = "西湖 & 曲院 #1 + 100% / ?= 🗺";
    private static int cases;

    public static void main(String[] args) {
        mode(AmapRouteHandoff.Mode.DRIVE, "0", "car");
        mode(AmapRouteHandoff.Mode.TRANSIT, "1", "bus");
        mode(AmapRouteHandoff.Mode.WALK, "2", "walk");
        mode(AmapRouteHandoff.Mode.CYCLE, "3", "ride");

        coordinate(180, 90, "180.0", "90.0");
        coordinate(-180, -90, "-180.0", "-90.0");
        coordinate(0.0000001, 0, "0.00000010", "0.0");

        rejected(180.01, LAT);
        rejected(-180.01, LAT);
        rejected(LON, 90.01);
        rejected(LON, -90.01);
        rejected(Double.NaN, LAT);
        rejected(LON, Double.POSITIVE_INFINITY);

        AmapRouteHandoff.Links comma = AmapRouteHandoff.links(LON, LAT, "西湖,曲院", AmapRouteHandoff.Mode.WALK);
        equal("西湖,曲院", query(URI.create(comma.nativeUri)).get("dname"));
        equal("120.15358,30.28746", query(URI.create(comma.webUri)).get("to"));
        cases++;

        equal(null, AmapRouteHandoff.links(LON, LAT, NAME, null));
        equal("com.autonavi.minimap", AmapRouteHandoff.AMAP_PACKAGE);
        cases++;

        System.out.println("PASS_AMAP_ROUTE_HANDOFF (" + cases + " cases)");
    }

    private static void mode(AmapRouteHandoff.Mode mode, String nativeMode, String webMode) {
        AmapRouteHandoff.Links links = AmapRouteHandoff.links(LON, LAT, NAME, mode);
        URI nativeUri = URI.create(links.nativeUri);
        equal("amapuri", nativeUri.getScheme());
        equal("route", nativeUri.getHost());
        equal("/plan/", nativeUri.getPath());
        equal(Map.of("sourceApplication", "com.example.travelguide", "dlat", "30.28746",
            "dlon", "120.15358", "dev", "0", "t", nativeMode, "dname", NAME), query(nativeUri));

        URI web = URI.create(links.webUri);
        equal("https", web.getScheme());
        equal("uri.amap.com", web.getHost());
        equal("/navigation", web.getPath());
        equal(Map.of("to", "120.15358,30.28746," + NAME, "mode", webMode,
            "src", "com.example.travelguide", "callnative", "0"), query(web));
        cases++;
    }

    private static void coordinate(double lon, double lat, String expectedLon, String expectedLat) {
        AmapRouteHandoff.Links links = AmapRouteHandoff.links(lon, lat, null, AmapRouteHandoff.Mode.DRIVE);
        Map<String, String> fields = query(URI.create(links.nativeUri));
        equal(expectedLon, fields.get("dlon"));
        equal(expectedLat, fields.get("dlat"));
        equal(null, fields.get("dname"));
        equal(expectedLon + "," + expectedLat, query(URI.create(links.webUri)).get("to"));
        cases++;
    }

    private static void rejected(double lon, double lat) {
        equal(null, AmapRouteHandoff.links(lon, lat, NAME, AmapRouteHandoff.Mode.WALK));
        cases++;
    }

    private static Map<String, String> query(URI uri) {
        equal(null, uri.getFragment());
        Map<String, String> result = new LinkedHashMap<>();
        for (String param : uri.getRawQuery().split("&")) {
            String[] pair = param.split("=", 2);
            equal(null, result.put(pair[0], URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        }
        return result;
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
