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
    private static final String[] FIELDS = {"id", "title", "preferences", "snapshot", "is_demo", "created_at",
        "route_json", "route_edited"};

    public DeviceItineraryStore(Context context) {
        this(context, "device_itineraries.db");
    }

    DeviceItineraryStore(Context context, String databaseName) {
        super(context.getApplicationContext(), databaseName, null, 2);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,"
            + " title TEXT NOT NULL, preferences TEXT NOT NULL, snapshot TEXT NOT NULL,"
            + " is_demo INTEGER NOT NULL CHECK(is_demo IN (0,1)), created_at INTEGER NOT NULL,"
            + " route_json TEXT, route_edited INTEGER NOT NULL DEFAULT 0 CHECK(route_edited IN (0,1)))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) {
            db.execSQL("ALTER TABLE trips ADD COLUMN route_json TEXT");
            db.execSQL("ALTER TABLE trips ADD COLUMN route_edited INTEGER NOT NULL DEFAULT 0 CHECK(route_edited IN (0,1))");
            return;
        }
        throw new IllegalStateException("No migration from " + oldVersion + " to " + newVersion);
    }

    public void save(String title, String preferences, String snapshot, boolean demo) {
        save(title, preferences, snapshot, demo, null);
    }

    void save(String title, String preferences, String snapshot, boolean demo, ItineraryRoute route) {
        if (title == null || title.trim().isEmpty() || title.length() > 500
                || preferences == null || preferences.length() > 500 || snapshot == null
                || snapshot.trim().isEmpty() || snapshot.length() > 10_000) {
            throw new IllegalArgumentException("Invalid itinerary");
        }
        ContentValues row = new ContentValues();
        row.put("title", !demo && route != null ? route.title() : title);
        row.put("preferences", preferences); row.put("snapshot", snapshot);
        row.put("is_demo", demo ? 1 : 0); row.put("created_at", System.currentTimeMillis());
        if (!demo && route != null) row.put("route_json", route.toJson());
        getWritableDatabase().insertOrThrow("trips", null, row);
    }

    public List<Entry> list() {
        List<Entry> items = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("trips", FIELDS, null, null, null, null, "id DESC", "60")) {
            while (c.moveToNext()) items.add(read(c));
        }
        return items;
    }

    Entry get(long id) {
        try (Cursor c = getReadableDatabase().query("trips", FIELDS, "id = ?",
                new String[]{Long.toString(id)}, null, null, null, "1")) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    long importCopy(ItineraryExchange.Trip trip) {
        ContentValues row = new ContentValues();
        row.put("title", trip.title);
        row.put("preferences", trip.preferences);
        row.put("snapshot", trip.snapshot);
        row.put("is_demo", trip.demo ? 1 : 0);
        row.put("created_at", trip.createdAt);
        row.put("route_edited", trip.routeEdited ? 1 : 0);
        if (trip.route != null) row.put("route_json", trip.route.toJson());
        return getWritableDatabase().insertOrThrow("trips", null, row);
    }

    boolean updateRoute(long id, String expectedJson, ItineraryRoute edited) {
        if (id <= 0 || expectedJson == null || edited == null) return false;
        ContentValues row = new ContentValues();
        row.put("title", edited.title());
        row.put("route_json", edited.toJson());
        row.put("route_edited", 1);
        return getWritableDatabase().update("trips", row, "id = ? AND route_json = ? AND is_demo = 0",
            new String[]{Long.toString(id), expectedJson}) == 1;
    }

    private Entry read(Cursor c) {
        boolean demo = c.getInt(4) == 1;
        return new Entry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), demo, c.getLong(5),
            demo ? null : c.getString(6), c.getInt(7) == 1);
    }

    public static final class Entry {
        public final String title, preferences, snapshot;
        public final boolean demo;
        public final long createdAt, id;
        final String routeJson;
        final ItineraryRoute route;
        final boolean routeEdited;

        ItineraryExchange.Trip forExchange() throws ItineraryExchange.BadFile {
            if (routeJson != null && route == null) throw new ItineraryExchange.BadFile(ItineraryExchange.Problem.INVALID);
            return new ItineraryExchange.Trip(title, preferences, snapshot, demo, createdAt, routeEdited, route);
        }

        public Entry(String title, String preferences, String snapshot, boolean demo, long createdAt) {
            this(0, title, preferences, snapshot, demo, createdAt, null, false);
        }

        private Entry(long id, String title, String preferences, String snapshot, boolean demo, long createdAt,
                String routeJson, boolean routeEdited) {
            this.id = id;
            this.title = title; this.preferences = preferences; this.snapshot = snapshot;
            this.demo = demo; this.createdAt = createdAt;
            this.routeJson = routeJson;
            this.route = ItineraryRoute.parse(routeJson);
            this.routeEdited = routeEdited;
        }
    }
}
