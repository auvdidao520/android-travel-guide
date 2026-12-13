package com.example.travelguide.itinerary;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Additive SQLite storage; other schema-v2 branches can open the same SQLite file. */
final class ItineraryDayStore {
    static final String TABLE = "trip_day_layouts";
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
        return load(store, id, true);
    }

    /**
     * Layout and route without visit marks, for the history map's
     * degraded read (#458/#473): when the one-statement snapshot
     * cannot be read, the day labels may still be shown, but the
     * returned {@code visited} is empty by construction and must
     * never be presented as progress -- the caller keeps progress
     * unknown and offers no next stop.
     */
    static State loadWithoutVisits(DeviceItineraryStore store, long id) {
        return load(store, id, false);
    }

    private static State load(DeviceItineraryStore store, long id, boolean withVisits) {
        if (id <= 0) return null;
        SQLiteDatabase db = store.getReadableDatabase();
        DeviceItineraryStore.Entry entry = store.get(id);
        if (entry == null || entry.route == null) return null;
        String stored = stored(db, id);
        ItineraryDays layout = stored == null ? ItineraryDays.initial(entry.route) : ItineraryDays.parse(stored, entry.route);
        if (layout == null) return null; // Never silently overwrite an unparseable layout.
        return new State(entry, layout, stored,
            withVisits ? visited(db, id) : java.util.Collections.emptySet());
    }

    /**
     * {@link #load} under one SQLite read snapshot, for export (#234):
     * route, day layout and visit marks must come from a single
     * committed state, never spliced across a concurrent edit that
     * commits between the individual SELECTs.
     *
     * <p>One SELECT statement is that snapshot and never asks for the
     * write lock (#349). The previous beginTransactionNonExclusive
     * was believed deferred but Android documents it as BEGIN
     * IMMEDIATE, so this read-only export contended for the write
     * slot and failed while another write transaction was open, even
     * though the last committed state was readable. Android offers
     * no deferred-transaction API (minSdk 26 included), and raw
     * BEGIN DEFERRED would desync Android's per-thread transaction
     * tracking on the shared connection, so the join below is the
     * read path. If the caller already holds a transaction, that
     * snapshot governs and load runs inside it directly.
     */
    static State loadSnapshot(DeviceItineraryStore store, long id) {
        if (id <= 0) return null;
        SQLiteDatabase db = store.getReadableDatabase();
        if (db.inTransaction()) return load(store, id);
        // The layout/visits tables are created lazily by their first
        // write; the statement can only join tables that exist. If
        // one appears (with its first row) between the check and the
        // statement, retry so the snapshot includes it instead of
        // splicing a newer route with a missing layout.
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean hasLayout = exists(db, TABLE);
            boolean hasVisits = exists(db, VISITS);
            State state = loadSnapshotOnce(db, id, hasLayout, hasVisits);
            if (exists(db, TABLE) == hasLayout && exists(db, VISITS) == hasVisits)
                return state;
        }
        throw new IllegalStateException("Day layout storage changed while exporting");
    }

    private static State loadSnapshotOnce(SQLiteDatabase db, long id,
                                          boolean hasLayout, boolean hasVisits) {
        String sql = "SELECT t.id, t.title, t.preferences, t.snapshot, t.is_demo,"
                + " t.created_at, t.route_json, t.route_edited, "
                + (hasLayout ? "l.layout_json" : "NULL") + ", "
                + (hasVisits
                    ? "(SELECT group_concat(stop_id, char(31)) FROM " + VISITS
                        + " v WHERE v.trip_id=t.id)"
                    : "NULL")
                + " FROM trips t"
                + (hasLayout ? " LEFT JOIN " + TABLE + " l ON l.trip_id=t.id" : "")
                + " WHERE t.id=?";
        try (Cursor cursor = db.rawQuery(sql, new String[]{Long.toString(id)})) {
            if (!cursor.moveToFirst()) return null;
            DeviceItineraryStore.Entry entry = DeviceItineraryStore.read(cursor);
            if (entry.route == null) return null;
            String stored = cursor.getString(8);
            ItineraryDays layout = stored == null
                    ? ItineraryDays.initial(entry.route)
                    : ItineraryDays.parse(stored, entry.route);
            if (layout == null) return null;
            Set<String> visited = new HashSet<>();
            String marks = cursor.getString(9);
            if (marks != null && !marks.isEmpty()) {
                for (String stopId : marks.split("\u001f", -1)) visited.add(stopId);
            }
            return new State(entry, layout, stored, visited);
        }
    }

    static boolean historyTableExists(SQLiteDatabase db) {
        return exists(db, TABLE);
    }

    static boolean hasSchedule(DeviceItineraryStore store, long id) {
        return stored(store.getReadableDatabase(), id) != null;
    }

    /**
     * The saved day layout parsed against the current route, for
     * read-only display (#687). Null when no layout is saved or
     * the stored layout no longer parses against this route --
     * callers that must tell those apart ask {@link #hasSchedule}
     * as well and label the fallback honestly.
     */
    static ItineraryDays layout(DeviceItineraryStore store, long id,
                                ItineraryRoute route) {
        if (route == null) return null;
        String stored = stored(store.getReadableDatabase(), id);
        return stored == null ? null : ItineraryDays.parse(stored, route);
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

    /**
     * @param restoreSingle the draft came from 恢复原始单日安排, a
     *        one-jump merge: recheck it here, against the visited
     *        marks this transaction just read, with the strict
     *        restore guard (#832). A stop marked visited after the
     *        editor loaded must not be merged into another day by
     *        borrowing the manual emptied-day explanation (#712);
     *        manual drafts keep that generic guard.
     */
    static Result save(DeviceItineraryStore store, State before, ItineraryDays next,
                       boolean restoreSingle) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            State current = load(store, before.entry.id);
            if (current == null) return Result.UNAVAILABLE;
            if (!current.entry.routeJson.equals(before.entry.routeJson)
                    || !java.util.Objects.equals(current.stored, before.stored)) return Result.CHANGED;
            String payload = next.json();
            if (ItineraryDays.parse(payload, current.entry.route) == null) return Result.UNAVAILABLE;
            boolean keeps = restoreSingle
                ? next.keepsVisitedOnRestore(current.days, current.visited)
                : next.keepsEditedVisited(current.days, current.visited);
            if (!keeps) return Result.VISITED;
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
