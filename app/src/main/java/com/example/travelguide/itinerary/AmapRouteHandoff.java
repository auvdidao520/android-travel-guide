package com.example.travelguide.itinerary;

import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.net.URLEncoder;

/** Hands one GCJ-02 destination to Amap; the destination app supplies the origin. */
public final class AmapRouteHandoff {
    public static final String AMAP_PACKAGE = "com.autonavi.minimap";
    private static final String SOURCE = "com.example.travelguide";

    public enum Mode {
        DRIVE("驾车", "0", "car"), TRANSIT("公交", "1", "bus"),
        WALK("步行", "2", "walk"), CYCLE("骑行", "3", "ride");

        public final String label;
        final String nativeValue, webValue;

        Mode(String label, String nativeValue, String webValue) {
            this.label = label;
            this.nativeValue = nativeValue;
            this.webValue = webValue;
        }
    }

    public static final class Links {
        public final String nativeUri, webUri;

        private Links(String nativeUri, String webUri) {
            this.nativeUri = nativeUri;
            this.webUri = webUri;
        }
    }

    public static Links links(double longitude, double latitude, String name, Mode mode) {
        if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || !Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || mode == null) return null;

        String lon = BigDecimal.valueOf(longitude).toPlainString();
        String lat = BigDecimal.valueOf(latitude).toPlainString();
        String nativeUri = "amapuri://route/plan/?sourceApplication=" + SOURCE
            + "&dlat=" + lat + "&dlon=" + lon + "&dev=0&t=" + mode.nativeValue
            + (name == null || name.isEmpty() ? "" : "&dname=" + encode(name));
        // The API's decoded 'to' value uses commas as field delimiters; an ambiguous name is optional.
        String destination = lon + "," + lat;
        if (name != null && !name.isEmpty() && !name.contains(",")) destination += "," + name;
        String webUri = "https://uri.amap.com/navigation?to=" + encode(destination)
            + "&mode=" + mode.webValue + "&src=" + SOURCE + "&callnative=0";
        return new Links(nativeUri, webUri);
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible); // Required on both Android and the host JVM.
        }
    }

    private AmapRouteHandoff() { }
}
