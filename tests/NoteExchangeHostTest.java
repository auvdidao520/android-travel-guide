package com.example.travelguide.notes;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import javax.imageio.ImageIO;

/** Runs the production parser/serializer with no Android dependencies. */
public final class NoteExchangeHostTest {
    private static final String EMPTY_PHOTOS = "\"photos\":[]";
    private static final String VALID =
            "{\"format\":\"travel-guide-note\",\"version\":1,\"title\":\"Test\",\"body\":\"Body\","
                    + EMPTY_PHOTOS + "}";
    private static int checks;

    public static void main(String[] args) throws IOException {
        byte[] jpeg = buildJpeg();
        String title = "西湖 \"日落\" 🚆";
        String body = "第一行\n第二行\t反斜杠 \\";
        NoteExchange.Payload written = new NoteExchange.Payload(title, body, "杭州", Collections.singletonList(jpeg));
        NoteExchange.Payload restored = read(NoteExchange.write(written));
        same(title, restored.content.title);
        same(body, restored.content.body);
        same("杭州", restored.place);
        same(1, restored.photoCount());
        same(true, Arrays.equals(jpeg, restored.photo(0)));
        same(true, ImageIO.read(new ByteArrayInputStream(restored.photo(0))) != null);
        byte[] original = jpeg.clone();
        NoteExchange.Payload immutable = new NoteExchange.Payload("title", "body", null,
                Collections.singletonList(original));
        original[0] = 0;
        byte[] exposed = immutable.photo(0);
        exposed[0] = 0;
        same(true, Arrays.equals(jpeg, read(NoteExchange.write(immutable)).photo(0)));
        same(false, NoteRules.accepts(" ", "", 0));
        same(true, NoteRules.accepts(" ", "", 1));
        same(false, NoteRules.accepts("\uD800", "body", 0));
        same("Test", read(VALID).content.title);
        same(null, read(VALID).place);
        same("Body", read(" \r\n" + VALID + "\t").content.body);
        // Issue #228: Windows "UTF-8 with BOM" re-save adds EF BB BF only.
        byte[] bom = new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf};
        byte[] plain = VALID.replace("Test", "西湖").getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[bom.length + plain.length];
        System.arraycopy(bom, 0, withBom, 0, bom.length);
        System.arraycopy(plain, 0, withBom, bom.length, plain.length);
        same("西湖", read(withBom).content.title);
        // Only one leading BOM is ignored; a second stays malformed.
        byte[] doubleBom = new byte[bom.length + withBom.length];
        System.arraycopy(bom, 0, doubleBom, 0, bom.length);
        System.arraycopy(withBom, 0, doubleBom, bom.length, withBom.length);
        rejected(doubleBom);
        same("🗺", read(VALID.replace("Test", "\\uD83D\\uDDFA")).content.title);
        same("http://example.org/guide", read(VALID.replace("Body", "http://example.org/guide")).content.body);

        rejected(VALID.replace("travel-guide-note", "calendar"));
        rejected(VALID.replace("\"version\":1", "\"version\":2"));
        rejected(VALID.replace("\"version\":1", "\"version\":1.0"));
        rejected(VALID.replace("\"version\":1", "\"version\":\"1\""));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":null"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"not_base64\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[{\"path\":\"/tmp/a.jpg\"}]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"content://abc/picture\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"file:///tmp/a.jpg\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"AAAAAA==\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"" + b64(new byte[]{-1,-40,-1,-39}) + "\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"" + b64(Arrays.copyOf(jpeg, jpeg.length - 2)) + "\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"photos\":[\"" + b64(oversizeJpeg()) + "\"]"));
        rejected(VALID.replace(EMPTY_PHOTOS, photoArray(jpeg, NoteRules.MAX_PHOTOS + 1)));
        same(NoteRules.MAX_PHOTOS,
                read(VALID.replace(EMPTY_PHOTOS, photoArray(jpeg, NoteRules.MAX_PHOTOS))).photoCount());
        rejected(VALID.replace("\"title\":\"Test\"", "\"title\":\"Test\",\"title\":\"Other\""));
        rejected(VALID.replace("\"title\":\"Test\"", "\"title\":\"Test\",\"titl\\u0065\":\"Other\""));
        rejected(VALID.replace("\"body\":\"Body\",", ""));
        rejected(VALID.replace("\"body\":\"Body\"", "\"body\":[]"));
        rejected(VALID.replace("\"body\":\"Body\"", "\"body\":" + repeat('[', 100_000) + repeat(']', 100_000)));
        rejected(VALID.replace("\"body\":\"Body\"", "\"body\":\"bad\nline\""));
        rejected(VALID.replace("Body", "\\uD800"));
        rejected(VALID.replace("Body", "\\uDC00"));
        rejected(VALID.replace("Body", "\\q"));
        rejected(VALID.replace("Test", repeat('a', NoteRules.MAX_TITLE + 1)));
        rejected(VALID.replace("Body", repeat('a', NoteRules.MAX_BODY + 1)));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"place\":\"" + repeat('a', NoteRules.MAX_PLACE + 1)
                + "\"," + EMPTY_PHOTOS));
        rejected(VALID.replace("Test", "").replace("Body", ""));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"pinId\":\"1\"," + EMPTY_PHOTOS));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"latitude\":30.2," + EMPTY_PHOTOS));
        rejected(VALID.replace(EMPTY_PHOTOS, "\"uri\":\"file:///tmp/test\"," + EMPTY_PHOTOS));
        rejected(VALID.substring(0, VALID.length() - 1) + ",}");
        rejected(VALID + "{}");
        rejected(VALID + repeat(' ', NoteExchange.MAX_FILE_BYTES));
        rejected(new byte[]{'{', '"', (byte) 0xc3, '(', '"', '}'});
        // Issue #399: the file is fully read and validated, then the
        // document provider throws from close(). That cleanup error
        // must not fail the import (the note would already be saved
        // and a retry would duplicate it).
        same("Test", NoteExchange.readAndClose(closeFails(VALID)).content.title);
        // A genuine read failure still propagates, and a close error
        // on top of it never masks the read failure.
        try {
            NoteExchange.readAndClose(closeFails("{not a note"));
            throw new AssertionError("Accepted invalid exchange via readAndClose");
        } catch (IOException expected) {
            checks++;
            same(false, "provider close failed".equals(expected.getMessage()));
        }
        // Issue #467: the document provider interrupts the transfer
        // mid-read. That is a read failure (retry the same file once
        // the provider recovers), not evidence the JSON is invalid,
        // so it must surface as its own type.
        try {
            NoteExchange.read(readFailsAfter(VALID, 16));
            throw new AssertionError("Accepted a truncated provider read");
        } catch (NoteExchange.ReadFailed expected) {
            checks++;
        }
        // A genuinely malformed file stays a plain invalid-file
        // failure, never a read failure.
        try {
            read("{not a note");
            throw new AssertionError("Accepted invalid exchange");
        } catch (NoteExchange.ReadFailed wrong) {
            throw new AssertionError("Malformed JSON reported as read failure");
        } catch (IOException expected) {
            checks++;
        }
        // Normal streams close cleanly through the same path.
        same("Test", NoteExchange.readAndClose(
            new ByteArrayInputStream(VALID.getBytes(StandardCharsets.UTF_8))).content.title);

        System.out.println("PASS " + checks + " production note-exchange format checks");
    }

    /** Stream that delivers its bytes, then throws only from close(). */
    private static java.io.InputStream closeFails(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)) {
            @Override public void close() throws IOException {
                throw new IOException("provider close failed");
            }
        };
    }

    /** Stream that delivers {@code limit} bytes, then fails like a provider drop. */
    private static java.io.InputStream readFailsAfter(String text, int limit) {
        java.io.InputStream bytes =
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        return new java.io.InputStream() {
            private int delivered;
            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                int count = read(one, 0, 1);
                return count == -1 ? -1 : one[0] & 0xff;
            }
            @Override public int read(byte[] buffer, int offset, int length)
                    throws IOException {
                if (delivered >= limit) throw new IOException("provider interrupted");
                int count = bytes.read(buffer, offset,
                    Math.min(length, limit - delivered));
                if (count > 0) delivered += count;
                return count;
            }
        };
    }

    private static byte[] buildJpeg() throws IOException {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        image.setRGB(3, 4, Color.ORANGE.getRGB());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "jpeg", output)) throw new IOException("Test fixture cannot be encoded");
        return output.toByteArray();
    }

    private static byte[] oversizeJpeg() {
        byte[] photo = new byte[NoteExchange.MAX_PHOTO_BYTES + 1];
        photo[0] = -1;
        photo[1] = -40;
        photo[2] = -1;
        photo[photo.length - 2] = -1;
        photo[photo.length - 1] = -39;
        return photo;
    }

    private static String b64(byte[] data) { return Base64.getEncoder().encodeToString(data); }
    private static String photoArray(byte[] photo, int total) {
        return "\"photos\":[" + String.join(",", Collections.nCopies(total, "\"" + b64(photo) + "\"")) + "]";
    }

    private static String repeat(char c, int n) {
        char[] chars = new char[n];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    private static NoteExchange.Payload read(String text) throws IOException {
        return read(text.getBytes(StandardCharsets.UTF_8));
    }

    private static NoteExchange.Payload read(byte[] bytes) throws IOException {
        return NoteExchange.read(new ByteArrayInputStream(bytes));
    }

    private static void rejected(String text) {
        rejected(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void rejected(byte[] value) {
        try {
            read(value);
            throw new AssertionError("Accepted invalid exchange");
        } catch (IOException expected) {
            checks++;
        }
    }

    private static void same(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
        checks++;
    }
}
