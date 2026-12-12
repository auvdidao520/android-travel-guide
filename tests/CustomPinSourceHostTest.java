package com.example.travelguide.places;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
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

        // #219: an imported name with an ordinary newline must not turn a
        // real coordinate into "no usable coordinate" in the planner. The
        // name is normalized to one line at import and the stop is usable.
        String newlineJson = "{\"format\":\"travel-pins-v1\",\"coordinateSystem\":\"GCJ-02\","
            + "\"pins\":[{\"name\":\"西湖\\n北门\",\"note\":\"\","
            + "\"latitude\":30.2407,\"longitude\":120.1488}]}";
        List<Place> newline = MapPinCodec.read(
            new ByteArrayInputStream(newlineJson.getBytes(StandardCharsets.UTF_8)));
        equal(1, newline.size());
        equal("西湖 北门", newline.get(0).name);
        if (!newline.get(0).hasCoordinates() || newline.get(0).routeStop() == null)
            throw new AssertionError("newline-named pin must be plannable");
        equal("西湖 北门", newline.get(0).routeStop().name);
        equal(120.1488, newline.get(0).routeStop().longitude);
        cases++;

        // #219: a pin saved before normalization (newline still in the
        // stored name, e.g. after a JSON round-trip) is rescued the same
        // way instead of being reported as coordinate-less.
        Place legacy = Place.fromSaved(newline.get(0).json().put("name", "西湖\r\n北门"));
        if (legacy.routeStop() == null)
            throw new AssertionError("legacy newline name must be plannable");
        equal("西湖 北门", legacy.routeStop().name);
        cases++;

        // #327: a pin imported before #219 kept the newline in its
        // stored name and in the id hash; re-importing the same file
        // after the upgrade produces the cleaned name and a different
        // id, yet it is the same marker and must dedupe against the
        // existing record instead of saving a second copy.
        Place preUpgrade = new Place("pin:legacy-id", MapPinCodec.CATEGORY,
            "西湖\n北门", "", "", "地图标记", "", "", "", "",
            120.1488, 30.2407, false);
        equal(true, MapPinCodec.sameMarker(preUpgrade, newline.get(0)));
        equal(true, MapPinCodec.sameMarker(newline.get(0), preUpgrade));
        cases++;
        // A pin saved after #219 (cleaned name/id) also dedupes
        // against the same re-import, and a hand-added copy too.
        equal(true, MapPinCodec.sameMarker(newline.get(0),
            MapPinCodec.point("西湖  北门", "", 30.2407, 120.1488)));
        cases++;
        // Different note, coordinates or name is a different marker;
        // an Amap POI is never the same marker as a local pin.
        equal(false, MapPinCodec.sameMarker(preUpgrade,
            MapPinCodec.point("西湖 北门", "别的备注", 30.2407, 120.1488)));
        equal(false, MapPinCodec.sameMarker(preUpgrade,
            MapPinCodec.point("西湖 北门", "", 30.2408, 120.1488)));
        equal(false, MapPinCodec.sameMarker(preUpgrade,
            MapPinCodec.point("灵隐寺", "", 30.2407, 120.1488)));
        equal(false, MapPinCodec.sameMarker(preUpgrade, amap));
        cases++;

        // #445: a name of only full-width spaces (U+3000) is blank to
        // the planner backend (Unicode trim) but Java trim/\\s missed
        // it, so the pin entered candidates and sank the whole trip.
        // Creation and import must reject it up front.
        try {
            MapPinCodec.point("\u3000", "", 30.2407, 120.1488);
            throw new AssertionError("full-width-space-only pin name must be rejected");
        } catch (IllegalArgumentException expected) { cases++; }
        String blankJson = "{\"format\":\"travel-pins-v1\",\"coordinateSystem\":\"GCJ-02\","
            + "\"pins\":[{\"name\":\"\\u3000\",\"note\":\"\","
            + "\"latitude\":30.2407,\"longitude\":120.1488}]}";
        try {
            MapPinCodec.read(new ByteArrayInputStream(blankJson.getBytes(StandardCharsets.UTF_8)));
            throw new AssertionError("full-width-space-only imported name must be rejected");
        } catch (MapPinCodec.InvalidFile expected) { cases++; }
        // Full-width space inside/around a real name collapses like
        // other whitespace; the stop stays plannable.
        Place wide = MapPinCodec.point("\u3000西湖\u3000北门\u3000", "", 30.2407, 120.1488);
        equal("西湖 北门", wide.name);
        equal("西湖 北门", wide.routeStop().name);
        cases++;
        // A pin stored before the fix with a blank-only name must not
        // become a candidate stop; a stored real name is rescued.
        Place storedBlank = new Place("pin:blank", MapPinCodec.CATEGORY,
            "\u3000", "", "", "地图标记", "", "", "", "", 120.1488, 30.2407, false);
        equal(null, storedBlank.routeStop());
        Place storedWide = new Place("pin:wide", MapPinCodec.CATEGORY,
            "西湖\u3000", "", "", "地图标记", "", "", "", "", 120.1488, 30.2407, false);
        equal("西湖", storedWide.routeStop().name);
        cases++;
        // The planner-side POI rule mirrors the backend trim too.
        try {
            new com.example.travelguide.itinerary.OvsaClient.Poi("A", "\u3000");
            throw new AssertionError("full-width-space-only POI name must be rejected");
        } catch (IllegalArgumentException expected) { cases++; }

        // #564: the provider delivered every byte and EOF and the file
        // validated, but close() threw: the import must stand instead
        // of being reported as an unreadable file with nothing saved.
        List<Place> closeFails = MapPinCodec.readAndClose(closeFails(json));
        equal(1, closeFails.size());
        equal("导入点", closeFails.get(0).name);
        cases++;
        // An invalid file whose close also fails is still invalid:
        // the read failure is not masked and nothing is committed.
        try {
            MapPinCodec.readAndClose(closeFails("{not pins"));
            throw new AssertionError("invalid pin file accepted via readAndClose");
        } catch (MapPinCodec.InvalidFile expected) { cases++; }
        // A mid-read failure still propagates even if close succeeds.
        try {
            MapPinCodec.readAndClose(new InputStream() {
                @Override public int read() throws IOException {
                    throw new IOException("provider died mid-read");
                }
            });
            throw new AssertionError("mid-read failure accepted via readAndClose");
        } catch (IOException expected) {
            if (expected instanceof MapPinCodec.InvalidFile)
                throw new AssertionError("mid-read failure misreported as invalid file");
            cases++;
        }

        System.out.println("PASS_CUSTOM_PIN_SOURCE (" + cases + " cases)");
    }

    private static InputStream closeFails(String contents) {
        return new FilterInputStream(
                new ByteArrayInputStream(contents.getBytes(StandardCharsets.UTF_8))) {
            @Override public void close() throws IOException {
                throw new IOException("provider close failed");
            }
        };
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
