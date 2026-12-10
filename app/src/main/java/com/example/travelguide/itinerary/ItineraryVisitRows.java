package com.example.travelguide.itinerary;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Additive local table; writers run inside the itinerary database transaction. */
final class ItineraryVisitRows {
    private static final String TABLE = "trip_visits";

    private static boolean exists(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                new String[]{TABLE})) {
            return cursor.moveToFirst();
        }
    }

    static Set<String> read(SQLiteDatabase db, long id) {
        Set<String> ids = new HashSet<>();
        if (!exists(db)) return ids;
        try (Cursor cursor = db.query(TABLE, new String[]{"stop_id"}, "trip_id=?",
                new String[]{Long.toString(id)}, null, null, null)) {
            while (cursor.moveToNext()) ids.add(cursor.getString(0));
        }
        return ids;
    }

    static void set(SQLiteDatabase db, long id, String stop, boolean visited) {
        if (!visited) {
            if (exists(db)) db.delete(TABLE, "trip_id=? AND stop_id=?", new String[]{Long.toString(id), stop});
            return;
        }
        if (!exists(db)) {
            db.execSQL("CREATE TABLE trip_visits (trip_id INTEGER NOT NULL, stop_id TEXT NOT NULL,"
                + " PRIMARY KEY (trip_id, stop_id))");
            db.execSQL("CREATE TRIGGER trip_visits_delete_trip AFTER DELETE ON trips"
                + " BEGIN DELETE FROM trip_visits WHERE trip_id=OLD.id; END");
        }
        ContentValues row = new ContentValues();
        row.put("trip_id", id);
        row.put("stop_id", stop);
        db.insertWithOnConflict(TABLE, null, row, SQLiteDatabase.CONFLICT_IGNORE);
    }

    static void retain(SQLiteDatabase db, long id, ItineraryRoute route) {
        if (!exists(db)) return;
        String[] args = new String[route.stops().size() + 1];
        args[0] = Long.toString(id);
        String[] placeholders = new String[args.length - 1];
        Arrays.fill(placeholders, "?");
        for (int i = 1; i < args.length; i++) args[i] = route.stops().get(i - 1).id;
        db.delete(TABLE, "trip_id=? AND stop_id NOT IN (" + String.join(",", placeholders) + ")", args);
    }

    private ItineraryVisitRows() { }
}
