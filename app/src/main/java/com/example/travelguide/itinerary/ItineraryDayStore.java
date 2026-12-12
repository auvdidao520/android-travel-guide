package com.example.travelguide.itinerary;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Additive SQLite storage; other schema-v2 branches can open the same SQLite file. */
final class ItineraryDayStore {
    private static final String TABLE = "trip_day_layouts";
    private static final String VISITS = "trip_visits"; // Optional visit-progress feature.
    private ItineraryDayStore() {}

    static final class State {
        final DeviceItineraryStore.Entry entry;
        final ItineraryDays days;
        final String stored;
        final Set<String> visited;

        State(DeviceItineraryStore.Entry entry, ItineraryDays days, String stored, Set<String> visited) {
            this.entry = entry; this.days = days; this.stored = stored;
            this.visited = Collections.unmodifiableSet(new HashSet<>(visited));
        }
    }

    enum Result { SAVED, CHANGED, VISITED, UNAVAILABLE }

    static State load(DeviceItineraryStore store, long id) {
        if (id <= 0) return null;
        SQLiteDatabase db = store.getReadableDatabase();
        DeviceItineraryStore.Entry entry = store.get(id);
        if (entry == null || entry.route == null) return null;
        String stored = stored(db, id);
        ItineraryDays layout = stored == null ? ItineraryDays.initial(entry.route) : ItineraryDays.parse(stored, entry.route);
        if (layout == null) return null; // Never silently overwrite an unparseable layout.
        return new State(entry, layout, stored, visited(db, id));
    }

    /**
     * {@link #load} under one SQLite read snapshot, for export (#234):
     * route, day layout and visit marks must come from a single
     * committed state, never spliced across a concurrent edit that
     * commits between the individual SELECTs. A non-exclusive
     * (deferred) transaction pins the read snapshot without taking
     * the write lock; if the caller already holds a transaction,
     * that snapshot governs and load runs inside it directly.
     */
    static State loadSnapshot(DeviceItineraryStore store, long id) {
        SQLiteDatabase db = store.getReadableDatabase();
        if (db.inTransaction()) return load(store, id);
        db.beginTransactionNonExclusive();
        try {
            State state = load(store, id);
            db.setTransactionSuccessful();
            return state;
        } finally { db.endTransaction(); }
    }

    static Set<Long> savedIds(DeviceItineraryStore store) {
        SQLiteDatabase db = store.getReadableDatabase();
        if (!exists(db, TABLE)) return Collections.emptySet();
        Set<Long> ids = new HashSet<>();
        try (Cursor cursor = db.query(TABLE, new String[]{"trip_id"}, null, null, null, null, null)) {
            while (cursor.moveToNext()) ids.add(cursor.getLong(0));
        }
        return ids;
    }

    static boolean hasSchedule(DeviceItineraryStore store, long id) {
        return stored(store.getReadableDatabase(), id) != null;
    }

    /**
     * Writes an imported trip's layout under its new id, inside the
     * import transaction (#35). The untouched default single day has no
     * row, matching save(); callers pass only a real saved layout.
     */
    static void writeImported(SQLiteDatabase db, long id, ItineraryDays days, ItineraryRoute route) {
        String payload = days == null ? null : days.storedJson(route);
        if (payload == null) return;
        create(db);
        ContentValues row = new ContentValues();
        row.put("trip_id", id);
        row.put("layout_json", payload);
        if (db.insertWithOnConflict(TABLE, null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0)
            throw new IllegalStateException("Day layout not persisted");
    }

    static Result save(DeviceItineraryStore store, State before, ItineraryDays next) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            State current = load(store, before.entry.id);
            if (current == null) return Result.UNAVAILABLE;
            if (!current.entry.routeJson.equals(before.entry.routeJson)
                    || !java.util.Objects.equals(current.stored, before.stored)) return Result.CHANGED;
            String payload = next.json();
            if (ItineraryDays.parse(payload, current.entry.route) == null) return Result.UNAVAILABLE;
            if (!next.keepsVisited(current.days, current.visited)) return Result.VISITED;
            if (next.storedJson(current.entry.route) == null) {
                if (current.stored != null) db.delete(TABLE, "trip_id=?", new String[]{Long.toString(current.entry.id)});
            } else {
                create(db);
                ContentValues row = new ContentValues();
                row.put("trip_id", current.entry.id);
                row.put("layout_json", payload);
                if (db.insertWithOnConflict(TABLE, null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0)
                    return Result.UNAVAILABLE;
            }
            db.setTransactionSuccessful();
            return Result.SAVED;
        } finally { db.endTransaction(); }
    }

    /**
     * The state a SAVED commit leaves behind, rebuilt locally when the
     * read-back fails (#196): the page advances to the committed
     * layout and its stored token instead of retrying the write with
     * the stale one. Visited marks stay as last read; save() still
     * rechecks them against the database inside its transaction.
     */
    static State committed(State before, ItineraryDays next) {
        return new State(before.entry, next, next.storedJson(before.entry.route), before.visited);
    }

    private static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS trip_day_layouts (trip_id INTEGER PRIMARY KEY, layout_json TEXT NOT NULL)");
        db.execSQL("CREATE TRIGGER IF NOT EXISTS trip_day_layout_delete AFTER DELETE ON trips"
            + " BEGIN DELETE FROM trip_day_layouts WHERE trip_id=OLD.id; END");
        // Older single-day editors cannot make the new partition inconsistent.
        db.execSQL("CREATE TRIGGER IF NOT EXISTS trip_day_layout_protect BEFORE UPDATE OF route_json ON trips"
            + " WHEN OLD.route_json IS NOT NEW.route_json"
            + " AND EXISTS (SELECT 1 FROM trip_day_layouts WHERE trip_id=OLD.id)"
            + " BEGIN SELECT RAISE(ABORT, 'itinerary has a saved day layout'); END");
    }

    private static String stored(SQLiteDatabase db, long id) {
        if (!exists(db, TABLE)) return null;
        try (Cursor cursor = db.query(TABLE, new String[]{"layout_json"}, "trip_id=?",
                new String[]{Long.toString(id)}, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    private static Set<String> visited(SQLiteDatabase db, long id) {
        if (!exists(db, VISITS)) return Collections.emptySet();
        Set<String> ids = new HashSet<>();
        try (Cursor cursor = db.query(VISITS, new String[]{"stop_id"}, "trip_id=?",
                new String[]{Long.toString(id)}, null, null, null)) {
            while (cursor.moveToNext()) ids.add(cursor.getString(0));
        }
        return ids;
    }

    private static boolean exists(SQLiteDatabase db, String name) {
        try (Cursor cursor = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                new String[]{name})) {
            return cursor.moveToFirst();
        }
    }
}
