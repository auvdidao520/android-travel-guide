package com.example.travelguide.notes;

import java.util.List;
import java.util.Objects;

/** Rules for a note regardless of whether it is edited locally or exchanged. */
final class NoteRules {
    static final int MAX_TITLE = 100;
    static final int MAX_BODY = 12_000;
    static final int MAX_PLACE = 120;
    static final int MAX_PHOTOS = 6;

    private NoteRules() {}

    static final class Content {
        final String title;
        final String body;
        final int photoCount;

        Content(String title, String body, int photoCount) {
            if (!accepts(title, body, photoCount)) {
                throw new IllegalArgumentException("游记内容为空、超过限制或无法保存。");
            }
            this.title = title;
            this.body = body;
            this.photoCount = photoCount;
        }
    }

    /** How a save must land once its update attempt is known. */
    enum Write { UPDATE, INSERT, GONE }

    /**
     * An existing note whose row no longer updates was deleted; saving
     * must report that instead of inserting the same id back to life
     * (issue #160). A new note inserts, and a retried new-note save
     * whose first write landed updates that row.
     */
    static Write write(boolean existing, int updatedRows) {
        if (updatedRows > 0) return Write.UPDATE;
        return existing ? Write.GONE : Write.INSERT;
    }

    /**
     * A failed note open must not strand the loading skeleton: direct
     * entry from 「我的」 rejects the list read started just before it,
     * so when no usable list was ever rendered the list is reloaded
     * (its own failure branch offers a retry). A rendered list or an
     * open editor stays as it is (issue #256).
     */
    static boolean reloadListAfterOpenFailure(boolean listRendered, boolean editing) {
        return !listRendered && !editing;
    }

    /**
     * Blank means no visible content: full-width spaces (U+3000 from
     * a Chinese IME) count exactly like half-width spaces. trim()
     * misses U+3000, which let a title of two full-width spaces save
     * as a blank card and pass import validation (issue #477);
     * strip() removes it.
     */
    static boolean blank(String value) {
        return value == null || value.strip().isEmpty();
    }

    /** Stored form: padding dropped, full-width padding included. */
    static String cleaned(String value) {
        return value == null ? "" : value.strip();
    }

    static boolean accepts(String title, String body, int pictures) {
        return validText(title, MAX_TITLE) && validText(body, MAX_BODY)
                && pictures >= 0 && pictures <= MAX_PHOTOS
                && (!blank(title) || !blank(body) || pictures > 0);
    }

    /**
     * Whether a submitted save carries exactly what the stored row
     * already holds -- same cleaned title/body, same linked place,
     * same photos in the same order. Confirming a save that already
     * landed (a restored pending save replaying its content, issue
     * #603) is unchanged and must not move {@code updated_at}, the
     * card date and recent-order key; any real difference is an
     * edit and updates it.
     */
    static boolean unchanged(String storedTitle, String storedBody,
                             String storedPinId, String storedPinLabel,
                             List<String> storedPhotos,
                             String title, String body,
                             String pinId, String pinLabel,
                             List<String> photos) {
        return cleaned(storedTitle).equals(cleaned(title))
                && cleaned(storedBody).equals(cleaned(body))
                && Objects.equals(storedPinId, pinId)
                && Objects.equals(storedPinLabel, pinLabel)
                && Objects.equals(storedPhotos, photos);
    }

    static boolean validText(String value, int limit) {
        if (value == null || value.length() > limit) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i))) return false;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }
}
