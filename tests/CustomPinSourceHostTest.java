package com.example.travelguide.places;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * Regression for issue #167: a marker added by hand on the map or imported
 * from a JSON file carries a local {@code pin:} id, yet its detail page was
 * labelled 「来源：高德地点搜索」 even though name, note and coordinates
 * never came from Amap search. Custom pins must read 「来源：本机自定义标记」;
 * a real Amap search result keeps its original source label.
 */
public final class CustomPinSourceHostTest {
    private static int cases;

    public static void main(String[] args) throws Exception {
        // Hand-added marker (long-press on the travel map).
        Place manual = MapPinCodec.point("集合点", "手工添加", 30.2407, 120.1488);
        equal("来源：本机自定义标记", MapPinCodec.sourceLabel(manual));
        cases++;

        // Marker imported from a travel-pins-v1 JSON file goes through the
        // same local id generator, so it gets the same local source.
        String json = "{\"format\":\"travel-pins-v1\",\"coordinateSystem\":\"GCJ-02\","
            + "\"pins\":[{\"name\":\"导入点\",\"note\":\"文件导入\","
            + "\"latitude\":30.2407,\"longitude\":120.1488}]}";
        List<Place> imported = MapPinCodec.read(
            new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        equal(1, imported.size());
        equal("来源：本机自定义标记", MapPinCodec.sourceLabel(imported.get(0)));
        cases++;

        // Control: an Amap POI search result (network POI id, no pin:
        // prefix) still shows the Amap search source with its category,
        // including after being saved and reopened from the local store.
        Place amap = new Place("B0FFG8J2K1", "景点", "西湖", "", "西湖区龙井路1号",
            "风景名胜", "", "", "", "", 120.1488, 30.2407, false);
        equal("来源：高德地点搜索 · 景点", MapPinCodec.sourceLabel(amap));
        cases++;

        System.out.println("PASS_CUSTOM_PIN_SOURCE (" + cases + " cases)");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
