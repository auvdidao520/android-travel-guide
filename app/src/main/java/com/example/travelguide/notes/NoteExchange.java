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
    /**
     * The provider stream could not be opened or read to the end
     * (#467): the file itself was never judged, so the UI advises
     * retrying the same file once the provider recovers instead of
     * asking for a valid JSON. Malformed content stays a plain
     * {@link IOException}.
     */
    static final class ReadFailed extends IOException {
        ReadFailed(Throwable cause) { super("未能读取游记文件。", cause); }
        ReadFailed(String message) { super(message); }
    }

    static final int MAX_PHOTO_BYTES = 450 * 1024;
    static final int MAX_PHOTO_EDGE = 960;
    static final int MAX_FILE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_BASE64_CHARS = 4 * ((MAX_PHOTO_BYTES + 2) / 3);
    private static final String FORMAT = "travel-guide-note";

    private NoteExchange() {}

    static final class Payload {
        final NoteRules.Content content;
        final String place;
        private final List<byte[]> photos;

        Payload(String title, String body, String place, List<byte[]> photos) throws IOException {
            if (photos == null || (place != null && !NoteRules.validText(place, NoteRules.MAX_PLACE))) {
                throw malformed();
            }
            try {
                this.content = new NoteRules.Content(title, body, photos.size());
            } catch (IllegalArgumentException invalid) {
                throw malformed();
            }
            this.place = place;
            List<byte[]> owned = new ArrayList<>(photos.size());
            for (byte[] photo : photos) {
                if (photo == null || photo.length < 5 || photo.length > MAX_PHOTO_BYTES) {
                    throw invalidPhoto();
                }
                byte[] copy = photo.clone();
                if (copy[0] != (byte) 0xff || copy[1] != (byte) 0xd8 || copy[2] != (byte) 0xff
                        || copy[copy.length - 2] != (byte) 0xff || copy[copy.length - 1] != (byte) 0xd9) {
                    throw invalidPhoto();
                }
                owned.add(copy);
            }
            this.photos = Collections.unmodifiableList(owned);
        }

        int photoCount() { return photos.size(); }
        byte[] photo(int index) { return photos.get(index).clone(); }
    }

    static byte[] write(Payload data) throws IOException {
        StringBuilder json = new StringBuilder();
        json.append("{\"format\":\"").append(FORMAT).append("\",\"version\":1,\"title\":");
        quote(json, data.content.title);
        json.append(",\"body\":");
        quote(json, data.content.body);
        if (data.place != null) {
            json.append(",\"place\":");
            quote(json, data.place);
        }
        json.append(",\"photos\":[");
        for (int i = 0; i < data.photos.size(); i++) {
            if (i != 0) json.append(',');
            byte[] photo = data.photos.get(i);
            json.append('"').append(Base64.getEncoder().encodeToString(photo)).append('"');
        }
        byte[] utf8 = json.append("]}\n").toString().getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_FILE_BYTES) throw tooLarge();
        return utf8;
    }

    /**
     * Read a whole note file and close the stream, distinguishing a
     * read failure from a cleanup failure (#399). {@link #read} only
     * returns after consuming the stream to EOF and validating the
     * payload, so a provider that then throws from {@code close()}
     * has not invalidated anything: the payload stands and the caller
     * may commit it. A read failure still propagates as-is (the close
     * error, if any, never masks it), and nothing is committed.
     */
    static Payload readAndClose(InputStream stream) throws IOException {
        Payload data;
        try {
            data = read(stream);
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
            // The file was fully read and validated; closing is
            // cleanup only and must not turn a good import into a
            // reported failure (which invites a duplicate retry).
        }
        return data;
    }

    static Payload read(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        while (true) {
            int count;
            try {
                count = stream.read(chunk);
            } catch (IOException interrupted) {
                // The provider dropped mid-transfer (#467): nothing
                // about the file's validity follows from this.
                throw new ReadFailed(interrupted);
            }
            if (count == -1) break;
            if (count == 0) continue;
            if (buffer.size() + count > MAX_FILE_BYTES) throw tooLarge();
            buffer.write(chunk, 0, count);
        }
        String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(buffer.toByteArray())).toString();
        // Windows editors may re-save as UTF-8 with BOM (#228): ignore
        // exactly one leading mark, as itinerary import already does.
        // A second mark, malformed UTF-8 and bad fields stay rejected.
        if (json.startsWith("\uFEFF")) json = json.substring(1);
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
                    title = parser.string(NoteRules.MAX_TITLE);
                    break;
                case "body":
                    body = parser.string(NoteRules.MAX_BODY);
                    break;
                case "place":
                    place = parser.string(NoteRules.MAX_PLACE);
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

    private static IOException invalidPhoto() {
        return new IOException("游记包含无效或过大的 JPEG 照片。");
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
                if (photos.size() >= NoteRules.MAX_PHOTOS) throw malformed();
                String encoded = string(MAX_BASE64_CHARS);
                byte[] photo;
                try {
                    photo = Base64.getDecoder().decode(encoded);
                } catch (IllegalArgumentException invalid) {
                    throw malformed();
                }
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
                if (c == '"') return out.toString();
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
