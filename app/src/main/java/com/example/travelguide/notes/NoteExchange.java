package com.example.travelguide.notes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Versioned, offline note exchange. This fixed JSON grammar has no recursive values or file references. */
final class NoteExchange {
    static final int MAX_TITLE = 100;
    static final int MAX_BODY = 12_000;
    static final int MAX_PLACE = 120;
    static final int MAX_PHOTOS = 6;
    static final int MAX_PHOTO_BYTES = 450 * 1024;
    static final int MAX_PHOTO_EDGE = 960;
    static final int MAX_FILE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_BASE64_CHARS = 4 * ((MAX_PHOTO_BYTES + 2) / 3);
    private static final String FORMAT = "travel-guide-note";

    private NoteExchange() {}

    static final class Payload {
        final String title;
        final String body;
        final String place;
        final List<byte[]> photos;

        Payload(String title, String body, String place, List<byte[]> photos) throws IOException {
            this.title = text(title, MAX_TITLE);
            this.body = text(body, MAX_BODY);
            this.place = place == null ? null : text(place, MAX_PLACE);
            if (photos == null || photos.size() > MAX_PHOTOS
                    || (title.trim().isEmpty() && body.trim().isEmpty() && photos.isEmpty())) {
                throw malformed();
            }
            for (byte[] photo : photos) validateJpeg(photo);
            this.photos = Collections.unmodifiableList(new ArrayList<>(photos));
        }
    }

    static byte[] write(Payload data) throws IOException {
        StringBuilder json = new StringBuilder();
        json.append("{\"format\":\"").append(FORMAT).append("\",\"version\":1,\"title\":");
        quote(json, data.title);
        json.append(",\"body\":");
        quote(json, data.body);
        if (data.place != null) {
            json.append(",\"place\":");
            quote(json, data.place);
        }
        json.append(",\"photos\":[");
        for (int i = 0; i < data.photos.size(); i++) {
            if (i != 0) json.append(',');
            byte[] photo = data.photos.get(i);
            validateJpeg(photo);
            json.append('"').append(Base64.getEncoder().encodeToString(photo)).append('"');
        }
        byte[] utf8 = json.append("]}\n").toString().getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_FILE_BYTES) throw tooLarge();
        return utf8;
    }

    static Payload read(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = stream.read(chunk)) != -1) {
            if (count == 0) continue;
            if (buffer.size() + count > MAX_FILE_BYTES) throw tooLarge();
            buffer.write(chunk, 0, count);
        }
        String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(buffer.toByteArray())).toString();
        Parser parser = new Parser(json);
        parser.expect('{');
        String title = null, body = null, place = null;
        List<byte[]> photos = null;
        Set<String> seen = new HashSet<>();
        do {
            String name = parser.string(12);
            if (!seen.add(name)) throw malformed();
            parser.expect(':');
            switch (name) {
                case "format":
                    if (!FORMAT.equals(parser.string(FORMAT.length()))) throw malformed();
                    break;
                case "version":
                    if (!parser.take('1')) throw malformed();
                    break;
                case "title":
                    title = parser.string(MAX_TITLE);
                    break;
                case "body":
                    body = parser.string(MAX_BODY);
                    break;
                case "place":
                    place = parser.string(MAX_PLACE);
                    break;
                case "photos":
                    photos = parser.photos();
                    break;
                default:
                    throw malformed();
            }
        } while (parser.take(','));
        parser.expect('}');
        parser.whitespace();
        if (parser.index != json.length() || !seen.contains("format") || !seen.contains("version")
                || title == null || body == null || photos == null) throw malformed();
        return new Payload(title, body, place, photos);
    }

    static void validateJpeg(byte[] photo) throws IOException {
        if (photo == null || photo.length < 5 || photo.length > MAX_PHOTO_BYTES
                || photo[0] != (byte) 0xff || photo[1] != (byte) 0xd8 || photo[2] != (byte) 0xff
                || photo[photo.length - 2] != (byte) 0xff || photo[photo.length - 1] != (byte) 0xd9) {
            throw new IOException("游记包含无效或过大的 JPEG 照片。");
        }
    }

    private static String text(String value, int limit) throws IOException {
        if (value == null || value.length() > limit) throw malformed();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i))) throw malformed();
            } else if (Character.isLowSurrogate(c)) {
                throw malformed();
            }
        }
        return value;
    }

    private static void quote(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '"') {
                out.append('\\').append(c);
            } else if (c < 0x20) {
                out.append("\\u00").append(Character.forDigit(c >>> 4, 16))
                        .append(Character.forDigit(c & 15, 16));
            } else {
                out.append(c);
            }
        }
        out.append('"');
    }

    private static IOException malformed() { return new IOException("这不是有效的旅行游记文件。"); }
    private static IOException tooLarge() { return new IOException("游记文件不能超过 4 MB。"); }

    private static final class Parser {
        private final String input;
        private int index;

        Parser(String input) { this.input = input; }

        List<byte[]> photos() throws IOException {
            List<byte[]> photos = new ArrayList<>();
            expect('[');
            if (take(']')) return photos;
            do {
                if (photos.size() >= MAX_PHOTOS) throw malformed();
                String encoded = string(MAX_BASE64_CHARS);
                byte[] photo;
                try {
                    photo = Base64.getDecoder().decode(encoded);
                } catch (IllegalArgumentException invalid) {
                    throw malformed();
                }
                validateJpeg(photo);
                photos.add(photo);
            } while (take(','));
            expect(']');
            return photos;
        }

        String string(int limit) throws IOException {
            expect('"');
            StringBuilder out = new StringBuilder(Math.min(limit, 512));
            while (index < input.length()) {
                char c = input.charAt(index++);
                if (c == '"') return text(out.toString(), limit);
                if (c < 0x20) throw malformed();
                if (c == '\\') c = escaped();
                if (out.length() == limit) throw malformed();
                out.append(c);
            }
            throw malformed();
        }

        private char escaped() throws IOException {
            if (index == input.length()) throw malformed();
            switch (input.charAt(index++)) {
                case '"': return '"';
                case '\\': return '\\';
                case '/': return '/';
                case 'b': return '\b';
                case 'f': return '\f';
                case 'n': return '\n';
                case 'r': return '\r';
                case 't': return '\t';
                case 'u':
                    int code = 0;
                    for (int i = 0; i < 4; i++) {
                        if (index == input.length()) throw malformed();
                        char hex = input.charAt(index++);
                        int value = hex >= '0' && hex <= '9' ? hex - '0'
                                : hex >= 'a' && hex <= 'f' ? hex - 'a' + 10
                                : hex >= 'A' && hex <= 'F' ? hex - 'A' + 10 : -1;
                        if (value < 0) throw malformed();
                        code = (code << 4) | value;
                    }
                    return (char) code;
                default: throw malformed();
            }
        }

        boolean take(char c) {
            whitespace();
            if (index == input.length() || input.charAt(index) != c) return false;
            index++;
            return true;
        }

        void expect(char c) throws IOException {
            if (!take(c)) throw malformed();
        }

        void whitespace() {
            while (index < input.length()) {
                char c = input.charAt(index);
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r') break;
                index++;
            }
        }
    }
}
