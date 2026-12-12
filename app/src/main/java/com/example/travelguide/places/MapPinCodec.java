package com.example.travelguide.places;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/** Portable, local markers; network POI identifiers are a separate namespace. */
final class MapPinCodec {
    static final int MAX_NAME = 80;
    static final int MAX_NOTE = 500;
    static final int MAX_PINS = 100;
    static final int MAX_BYTES = 256 * 1024;
    static final String CATEGORY = "自定义标记";
    private static final String ID_PREFIX = "pin:";
    private static final String FORMAT = "travel-pins-v1";
    // Whitespace the planner backend's Unicode trim treats as blank
    // (#445): Java trim/\\s stop at ASCII, so a name of only
    // full-width spaces (U+3000) used to pass here and then sink the
    // whole trip at submit. Same set as JS trim, plus controls.
    private static final String BLANK_RUN =
        "[\\s\\p{Cc}\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+";

    private MapPinCodec() {}

    static final class InvalidFile extends IOException {
        InvalidFile(String message) { super(message); }
        InvalidFile(String message, Throwable cause) { super(message, cause); }
    }

    static Place point(String name, String note, double latitude, double longitude) {
        String title = clean(name, MAX_NAME, false, "名称");
        String description = clean(note, MAX_NOTE, true, "备注");
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180)
            throw new IllegalArgumentException("经纬度无效");
        if (latitude == 0d) latitude = 0d;
        if (longitude == 0d) longitude = 0d;
        String key = title.length() + ":" + title + description.length() + ":" + description
                + ":" + Double.toString(latitude) + ":" + Double.toString(longitude);
        return new Place(ID_PREFIX + sha256(key), CATEGORY, title, description, "", "地图标记",
                "", "", "", "", longitude, latitude, false);
    }

    /**
     * Whether two local markers are the same marker (#327). Identity
     * is the marker itself -- one-line name, note and coordinates --
     * not the stored id: pins saved before #219 hashed the raw
     * multi-line name into their id, so re-importing the same file
     * after the upgrade minted a second id for the same place. The
     * display cleaning stays; dedupe compares the cleaned form on
     * both sides, so the pre-upgrade record (and any note/visit
     * links to its id) is kept and nothing is inserted twice. A
     * network POI is never the same marker as a local pin.
     */
    static boolean isLocalMarker(Place place) {
        return place != null && place.id.startsWith(ID_PREFIX);
    }

    static boolean sameMarker(Place a, Place b) {
        if (a == null || b == null) return false;
        if (!isLocalMarker(a) || !isLocalMarker(b)) return false;
        if (!a.hasCoordinates() || !b.hasCoordinates()) return false;
        return oneLine(a.name).equals(oneLine(b.name))
            && a.description.strip().equals(b.description.strip())
            && a.latitude == b.latitude && a.longitude == b.longitude;
    }

    private static String oneLine(String name) {
        return name == null ? "" : name.replaceAll(BLANK_RUN, " ").strip();
    }

    /**
     * Detail-page source line. Hand-added and file-imported markers share
     * the local {@code pin:} id namespace, so neither is an Amap search
     * result; only network POI ids keep the Amap search source. The GCJ-02
     * coordinate note is shown separately and does not imply Amap data.
     */
    static String sourceLabel(Place place) {
        return place.id.startsWith(ID_PREFIX)
                ? "来源：本机自定义标记"
                : "来源：高德地点搜索 · " + place.category;
    }

    /**
     * Read a whole pin file and close the stream, distinguishing a
     * read failure from a cleanup failure (#564, as note import does
     * since #399 and itinerary import since #474). {@link #read}
     * only returns after consuming the stream to EOF and validating
     * every pin, so a provider that then throws from {@code close()}
     * has not invalidated anything: the pins stand and the caller
     * may save them. A read failure still propagates as-is (the
     * close error, if any, never masks it), and nothing is saved.
     */
    static List<Place> readAndClose(InputStream stream) throws IOException {
        List<Place> pins;
        try {
            pins = read(stream);
        } catch (IOException | RuntimeException readFailure) {
            try {
                stream.close();
            } catch (IOException | RuntimeException cleanup) {
                readFailure.addSuppressed(cleanup);
            }
            throw readFailure;
        }
        try {
            stream.close();
        } catch (IOException | RuntimeException cleanupAfterCompleteRead) {
            // Fully read and validated; closing is cleanup only and
            // must not turn a good import into a reported failure.
        }
        return pins;
    }

    static List<Place> read(InputStream stream) throws IOException {
        byte[] bytes;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = stream.read(buffer)) != -1;) {
                if (out.size() + n > MAX_BYTES) throw new InvalidFile("文件超过 256 KB");
                out.write(buffer, 0, n);
            }
            bytes = out.toByteArray();
        }
        String contents;
        try {
            contents = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw new InvalidFile("文件不是有效的 UTF-8", invalid);
        }
        if (contents.startsWith("\ufeff")) contents = contents.substring(1);
        try {
            JSONTokener tokener = new JSONTokener(contents);
            Object document = tokener.nextValue();
            if (!(document instanceof JSONObject) || tokener.nextClean() != '\0')
                throw new InvalidFile("请选择只含一个对象的 JSON 文件");
            JSONObject root = (JSONObject) document;
            if (!FORMAT.equals(root.opt("format")) || !"GCJ-02".equals(root.opt("coordinateSystem")))
                throw new InvalidFile("格式必须是 travel-pins-v1，坐标系必须为 GCJ-02");
            JSONArray pins = root.optJSONArray("pins");
            if (pins == null || pins.length() < 1 || pins.length() > MAX_PINS)
                throw new InvalidFile("文件须包含 1–100 个标记");
            List<Place> parsed = new ArrayList<>(pins.length());
            for (int i = 0; i < pins.length(); i++) {
                try {
                    JSONObject pin = pins.getJSONObject(i);
                    Object name = pin.opt("name");
                    Object note = pin.has("note") ? pin.opt("note") : "";
                    Object latitude = pin.opt("latitude");
                    Object longitude = pin.opt("longitude");
                    if (!(name instanceof String) || !(note instanceof String)
                            || !(latitude instanceof Number) || !(longitude instanceof Number))
                        throw new IllegalArgumentException("类型无效");
                    parsed.add(point((String) name, (String) note,
                            ((Number) latitude).doubleValue(), ((Number) longitude).doubleValue()));
                } catch (org.json.JSONException | IllegalArgumentException e) {
                    throw new InvalidFile("第 " + (i + 1) + " 条标记的名称、备注或经纬度无效", e);
                }
            }
            return parsed;
        } catch (org.json.JSONException | StackOverflowError invalid) {
            throw new InvalidFile("无法读取标记 JSON", invalid);
        }
    }

    private static String clean(String data, int max, boolean empty, String fieldName) {
        if (data == null || data.length() > max)
            throw new IllegalArgumentException(fieldName + "须使用 " + (empty ? "0" : "1") + "–" + max + " 字以内");
        String trimmed = data.strip();
        // A marker name is one line everywhere downstream: the planner's
        // POI name rule rejects control characters, so a name imported
        // with an ordinary newline used to keep its real coordinates yet
        // be reported as coordinate-less (#219). Collapse whitespace and
        // control runs in the name to single spaces at import; the note
        // keeps its line breaks.
        if (!empty) trimmed = trimmed.replaceAll(BLANK_RUN, " ").strip();
        if (!empty && trimmed.isEmpty())
            throw new IllegalArgumentException(fieldName + "须使用 1–" + max + " 字以内");
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '\0' || (Character.isHighSurrogate(ch) && (i + 1 >= trimmed.length()
                    || !Character.isLowSurrogate(trimmed.charAt(++i)))) || Character.isLowSurrogate(ch))
                throw new IllegalArgumentException(fieldName + "有无效字符");
        }
        return trimmed;
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            char[] out = new char[digest.length * 2];
            String hex = "0123456789abcdef";
            for (int i = 0; i < digest.length; i++) {
                out[i * 2] = hex.charAt((digest[i] & 0xff) >>> 4);
                out[i * 2 + 1] = hex.charAt(digest[i] & 0xf);
            }
            return new String(out);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
