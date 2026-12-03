package com.example.travelguide.itinerary;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Install-local guest history, physically separate from legacy account data. */
public final class DeviceItineraryStore extends SQLiteOpenHelper {
    public static final String PLACE_OWNER = "device-local";
    private static final String[] FIELDS = {"title", "preferences", "snapshot", "is_demo", "created_at"};

    public DeviceItineraryStore(Context context) {
        super(context.getApplicationContext(), "device_itineraries.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,"
            + " title TEXT NOT NULL, preferences TEXT NOT NULL, snapshot TEXT NOT NULL,"
            + " is_demo INTEGER NOT NULL CHECK(is_demo IN (0,1)), created_at INTEGER NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("No migration from " + oldVersion + " to " + newVersion);
    }

    public void save(String title, String preferences, String snapshot, boolean demo) {
        if (title == null || title.trim().isEmpty() || title.length() > 500
                || preferences == null || preferences.length() > 500 || snapshot == null
                || snapshot.trim().isEmpty() || snapshot.length() > 10_000) {
            throw new IllegalArgumentException("Invalid itinerary");
        }
        ContentValues row = new ContentValues();
        row.put("title", title); row.put("preferences", preferences); row.put("snapshot", snapshot);
        row.put("is_demo", demo ? 1 : 0); row.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertOrThrow("trips", null, row);
    }

    public List<Entry> list() {
        List<Entry> items = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("trips", FIELDS, null, null, null, null, "id DESC", "60")) {
            while (c.moveToNext()) items.add(new Entry(
                c.getString(0), c.getString(1), c.getString(2), c.getInt(3) == 1, c.getLong(4)));
        }
        return items;
    }

    public static final class Entry {
        public final String title, preferences, snapshot;
        public final boolean demo;
        public final long createdAt;
        public Entry(String title, String preferences, String snapshot, boolean demo, long createdAt) {
            this.title = title; this.preferences = preferences; this.snapshot = snapshot;
            this.demo = demo; this.createdAt = createdAt;
        }
    }
}
