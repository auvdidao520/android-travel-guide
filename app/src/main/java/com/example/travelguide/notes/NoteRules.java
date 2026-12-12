package com.example.travelguide.notes;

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
