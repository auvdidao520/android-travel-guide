package com.example.travelguide.itinerary;

/** One saved itinerary, shared by the guest store and the legacy account store. */
public final class ItineraryEntry {
    public static final int MAX_TITLE_LENGTH = 500;
    public static final int MAX_PREFERENCES_LENGTH = 500;
    public static final int MAX_SNAPSHOT_LENGTH = 10_000;
    public static final int HISTORY_LIMIT = 60;

    public final String title, preferences, snapshot;
    public final boolean demo;
    public final long createdAt;
    /** Legacy account row id, the paging cursor (#351); 0 when unknown. */
    public final long id;

    public ItineraryEntry(String title, String preferences, String snapshot, boolean demo, long createdAt) {
        this(0, title, preferences, snapshot, demo, createdAt);
    }

    public ItineraryEntry(long id, String title, String preferences, String snapshot,
                          boolean demo, long createdAt) {
        this.id = id;
        this.title = title; this.preferences = preferences; this.snapshot = snapshot;
        this.demo = demo; this.createdAt = createdAt;
    }

    public static boolean isValid(String title, String preferences, String snapshot) {
        return title != null && !title.trim().isEmpty() && title.length() <= MAX_TITLE_LENGTH
            && preferences != null && preferences.length() <= MAX_PREFERENCES_LENGTH
            && snapshot != null && !snapshot.trim().isEmpty() && snapshot.length() <= MAX_SNAPSHOT_LENGTH;
    }
}
