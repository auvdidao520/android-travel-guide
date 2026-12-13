package com.example.travelguide.itinerary;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Install-local guest history, physically separate from legacy account data. */
public final class DeviceItineraryStore extends SQLiteOpenHelper {
    public static final String PLACE_OWNER = "device-local";
    private static final String[] FIELDS = {"id", "title", "preferences", "snapshot", "is_demo", "created_at",
        "route_json", "route_edited"};

    public DeviceItineraryStore(Context context) {
        this(context, "device_itineraries.db");
    }

    public DeviceItineraryStore(Context context, String databaseName) {
        super(context.getApplicationContext(), databaseName, null, 3);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,"
            + " title TEXT NOT NULL, preferences TEXT NOT NULL, snapshot TEXT NOT NULL,"
            + " is_demo INTEGER NOT NULL CHECK(is_demo IN (0,1)), created_at INTEGER NOT NULL,"
            + " route_json TEXT, route_edited INTEGER NOT NULL DEFAULT 0 CHECK(route_edited IN (0,1)),"
            + " save_operation_id TEXT)");
        createSaveOperationIndex(db);
    }

    private static void createSaveOperationIndex(SQLiteDatabase db) {
        // One row per save operation; plain saves/imports keep NULL and stay unlimited.
        db.execSQL("CREATE UNIQUE INDEX trips_save_operation_id"
            + " ON trips(save_operation_id) WHERE save_operation_id IS NOT NULL");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (newVersion != 3 || oldVersion < 1 || oldVersion > 2) {
            throw new IllegalStateException("No migration from " + oldVersion + " to " + newVersion);
        }
        if (oldVersion == 1) {
            db.execSQL("ALTER TABLE trips ADD COLUMN route_json TEXT");
            db.execSQL("ALTER TABLE trips ADD COLUMN route_edited INTEGER NOT NULL DEFAULT 0 CHECK(route_edited IN (0,1))");
        }
        db.execSQL("ALTER TABLE trips ADD COLUMN save_operation_id TEXT");
        createSaveOperationIndex(db);
    }

    public void save(String title, String preferences, String snapshot, boolean demo) {
        save(title, preferences, snapshot, demo, null);
    }

    void save(String title, String preferences, String snapshot, boolean demo, ItineraryRoute route) {
        insert(title, preferences, snapshot, demo, route, null);
    }

    /** Outcome of {@link #saveOnce}; only {@link #isSaved()} may be shown as 已保存. */
    enum SaveResult {
        INSERTED, ALREADY_SAVED, CONFLICT;

        boolean isSaved() {
            return this != CONFLICT;
        }
    }

    /**
     * Saves one plan exactly once per {@code operationId}: retrying the same
     * plan's save (e.g. rotation dropped the completion callback and the
     * recreated page offers 保存 again) returns {@link SaveResult#ALREADY_SAVED}
     * without a second row, while an independent plan carries a fresh ID and
     * inserts its own row even if its content is identical to an earlier trip.
     * Reusing an ID for different content is a {@link SaveResult#CONFLICT} —
     * the stored row is some other save, so this content was not saved.
     * The route compares as part of identity ({@link ItinerarySaveIdentity}):
     * same-named stops can keep the text identical while the coordinates
     * change, and this save's receipt must not vouch for a route it never
     * stored (#163). With the route unchanged, a leg label re-derived
     * from a road result after the save is not a conflict either
     * (#192). Title stays uncompared, and a route edited in history
     * after the save landed still counts as this save. The class lock
     * serializes check-then-insert across Activity instances; the unique
     * index covers writers outside this process.
     */
    SaveResult saveOnce(String operationId, String title, String preferences, String snapshot,
            boolean demo, ItineraryRoute route) {
        if (operationId == null || operationId.isBlank()) {
            throw new IllegalArgumentException("Missing save operation id");
        }
        if (!ItineraryEntry.isValid(title, preferences, snapshot)) {
            throw new IllegalArgumentException("Invalid itinerary");
        }
        String routeJson = !demo && route != null ? route.toJson() : null;
        synchronized (DeviceItineraryStore.class) {
            SaveResult existing = operationOutcome(operationId, preferences, snapshot, demo, routeJson);
            if (existing != null) return existing;
            try {
                insert(title, preferences, snapshot, demo, route, operationId);
                return SaveResult.INSERTED;
            } catch (SQLiteConstraintException raced) {
                SaveResult outcome = operationOutcome(operationId, preferences, snapshot, demo, routeJson);
                if (outcome != null) return outcome;
                throw raced;
            }
        }
    }

    /** ALREADY_SAVED/CONFLICT if this operation already landed, else null. */
    private SaveResult operationOutcome(String operationId, String preferences, String snapshot,
            boolean demo, String routeJson) {
        try (Cursor c = getReadableDatabase().query("trips",
                new String[]{"preferences", "snapshot", "is_demo", "route_json", "route_edited"},
                "save_operation_id = ?", new String[]{operationId}, null, null, null, "1")) {
            if (!c.moveToFirst()) return null;
            boolean same = ItinerarySaveIdentity.matches(preferences, snapshot, demo, routeJson,
                    c.getString(0), c.getString(1), c.getInt(2) == 1,
                    c.getString(3), c.getInt(4) == 1);
            return same ? SaveResult.ALREADY_SAVED : SaveResult.CONFLICT;
        }
    }

    /** Whether this plan's save already landed, for reconciling after recreation. */
    boolean containsOperation(String operationId) {
        if (operationId == null || operationId.isBlank()) return false;
        try (Cursor c = getReadableDatabase().query("trips", new String[]{"id"},
                "save_operation_id = ?", new String[]{operationId}, null, null, null, "1")) {
            return c.moveToFirst();
        }
    }

    private static String storedTitle(String title, boolean demo, ItineraryRoute route) {
        return !demo && route != null ? route.title() : title;
    }

    private void insert(String title, String preferences, String snapshot, boolean demo, ItineraryRoute route,
            String operationId) {
        if (!ItineraryEntry.isValid(title, preferences, snapshot)) {
            throw new IllegalArgumentException("Invalid itinerary");
        }
        ContentValues row = new ContentValues();
        row.put("title", storedTitle(title, demo, route));
        row.put("preferences", preferences); row.put("snapshot", snapshot);
        row.put("is_demo", demo ? 1 : 0); row.put("created_at", System.currentTimeMillis());
        if (!demo && route != null) row.put("route_json", route.toJson());
        if (operationId != null) row.put("save_operation_id", operationId);
        getWritableDatabase().insertOrThrow("trips", null, row);
    }

    /** One page of history; {@link #list()} is only the newest page, not all of it. */
    static final int PAGE_SIZE = 60;

    /**
     * History orders by the trip's own {@code created_at} — the date the
     * card badge shows — newest first, with id breaking same-timestamp
     * ties. Ordering by id alone put freshly imported old trips (import
     * keeps the file's original date) ahead of newer saves, so the newest
     * trip landed behind 「加载更早行程」 (#200). Both cursor fragments
     * take {@code (created_at, created_at, id)} of the boundary row.
     */
    static final String HISTORY_ORDER = "created_at DESC, id DESC";
    static final String OLDER_THAN_CURSOR = "(created_at < ? OR (created_at = ? AND id < ?))";
    static final String LOADED_FROM_CURSOR = "(created_at > ? OR (created_at = ? AND id >= ?))";

    /** Newest page only (preview/first screen); page older trips with {@link #listBefore}. */
    public List<Entry> list() {
        return query(null, null, Integer.toString(PAGE_SIZE));
    }

    /**
     * The page of trips older than {@code cursor} (the oldest trip already
     * shown), newest first. Cursor (not offset) paging, so a trip saved
     * while paging cannot shift older rows into duplicates or gaps.
     */
    List<Entry> listBefore(Entry cursor) {
        return query(OLDER_THAN_CURSOR, cursorArgs(cursor), Integer.toString(PAGE_SIZE));
    }

    /**
     * Every trip from {@code oldest} (the oldest trip already loaded) up
     * to the newest, newest first: the interval the history page has
     * already loaded (first page plus any older pages), re-read in one
     * query so a refresh after returning from a detail page keeps that
     * interval instead of snapping back to the first page (#149). Trips
     * saved meanwhile are included, deleted ones drop out, an import
     * older than the interval stays behind 「加载更早行程」, and the single
     * ordered query cannot duplicate or skip rows inside the interval.
     * Bounded by what was already loaded plus newer trips since, never by
     * the whole history.
     */
    List<Entry> listLoadedFrom(Entry oldest) {
        return listLoadedFrom(oldest.id, oldest.createdAt);
    }

    /** As {@link #listLoadedFrom(Entry)} from a boundary restored out of
     *  saved state, where no Entry instance survived recreation (#239). */
    List<Entry> listLoadedFrom(long oldestId, long oldestCreatedAt) {
        return query(LOADED_FROM_CURSOR, cursorArgs(oldestId, oldestCreatedAt), null);
    }

    List<Entry> listHistory() {
        return queryHistory(null, null, Integer.toString(PAGE_SIZE));
    }

    List<Entry> listHistoryBefore(Entry cursor) {
        return queryHistory(OLDER_THAN_CURSOR, cursorArgs(cursor), Integer.toString(PAGE_SIZE));
    }

    List<Entry> listHistoryFrom(long oldestId, long oldestCreatedAt) {
        return queryHistory(LOADED_FROM_CURSOR, cursorArgs(oldestId, oldestCreatedAt), null);
    }

    /** Read the route and its day layout as a single SQLite snapshot (#864).
     *  A plain trip read instead preserves the list after a layout-only
     *  failure, with its per-card schedule state marked unknown. */
    private List<Entry> queryHistory(String where, String[] args, String limit) {
        SQLiteDatabase db = getReadableDatabase();
        try {
            // The first saved layout creates the table lazily. If it
            // appeared between checking and selecting, repeat the page
            // with the join, rather than declaring every row unscheduled.
            for (int attempt = 0; attempt < 3; attempt++) {
                boolean hasLayouts = ItineraryDayStore.historyTableExists(db);
                String sql = "SELECT t." + String.join(", t.", FIELDS) + ", "
                    + (hasLayouts ? "l.layout_json" : "NULL") + " FROM trips t"
                    + (hasLayouts ? " LEFT JOIN " + ItineraryDayStore.TABLE + " l ON l.trip_id=t.id" : "")
                    + (where == null ? "" : " WHERE " + where)
                    + " ORDER BY " + HISTORY_ORDER
                    + (limit == null ? "" : " LIMIT " + limit);
                List<Entry> items = new ArrayList<>();
                try (Cursor c = db.rawQuery(sql, args)) {
                    while (c.moveToNext()) items.add(read(c, true));
                }
                if (hasLayouts || !ItineraryDayStore.historyTableExists(db)) return items;
            }
        } catch (RuntimeException unreadable) {
            // The layout table is optional; a readable trip row is still useful.
        }
        return query(where, args, limit);
    }

    private static String[] cursorArgs(Entry cursor) {
        return cursorArgs(cursor.id, cursor.createdAt);
    }

    private static String[] cursorArgs(long id, long createdAt) {
        String created = Long.toString(createdAt);
        return new String[]{created, created, Long.toString(id)};
    }

    private List<Entry> query(String where, String[] args, String limit) {
        List<Entry> items = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("trips", FIELDS, where, args,
                null, null, HISTORY_ORDER, limit)) {
            while (c.moveToNext()) items.add(read(c));
        }
        return items;
    }

    /** Exact total plus the newest previews, from one read (#482). */
    public static final class Snapshot {
        public final int total;
        public final List<Entry> recent;

        private Snapshot(int total, List<Entry> recent) {
            this.total = total;
            this.recent = recent;
        }
    }

    /**
     * The exact total and the newest {@code limit} trips in ONE
     * statement, so 「我的」 can never render a total from before a
     * concurrent save/import above previews from after it (#482;
     * saved places already read this way, #260). A single statement
     * is one read snapshot and never asks for the write lock (#349).
     * An empty history has no rows and a total of zero.
     */
    public Snapshot snapshot(int limit) {
        if (limit < 1) throw new IllegalArgumentException("Snapshot limit must be positive");
        // The day layout rides the same statement (#805): the
        // profile preview groups stops by the saved days, so it
        // must read the layout the history cards read, in the same
        // snapshot as the total. A layout-only failure falls back
        // to the plain read (schedule unknown), never a blank
        // preview -- the same rule as queryHistory.
        SQLiteDatabase db = getReadableDatabase();
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean hasLayouts = ItineraryDayStore.historyTableExists(db);
            try {
                Snapshot snapshot = snapshotQuery(db, limit, hasLayouts);
                if (hasLayouts || !ItineraryDayStore.historyTableExists(db))
                    return snapshot;
            } catch (RuntimeException unreadable) {
                if (!hasLayouts) throw unreadable;
                break;
            }
        }
        return snapshotQuery(db, limit, false);
    }

    private Snapshot snapshotQuery(SQLiteDatabase db, int limit, boolean withLayout) {
        List<Entry> recent = new ArrayList<>();
        int total = 0;
        String sql = "SELECT t." + String.join(", t.", FIELDS) + ", "
            + (withLayout ? "l.layout_json" : "NULL")
            + ", (SELECT COUNT(*) FROM trips) AS total FROM trips t"
            + (withLayout ? " LEFT JOIN " + ItineraryDayStore.TABLE
                + " l ON l.trip_id=t.id" : "")
            + " ORDER BY " + HISTORY_ORDER + " LIMIT ?";
        try (Cursor c = db.rawQuery(sql, new String[]{Integer.toString(limit)})) {
            while (c.moveToNext()) {
                total = c.getInt(FIELDS.length + 1);
                recent.add(read(c, withLayout));
            }
        }
        return new Snapshot(total, recent);
    }

    /** Exact number of stored trips, however many pages that spans. */
    public int count() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM trips", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /**
     * Trips older than {@code cursor} (the oldest trip already shown):
     * exactly what 「加载更早行程」 can still reach. Counting the whole
     * table and subtracting the shown rows mislabels a trip saved
     * meanwhile — newer than everything shown — as an older remainder
     * that paging can never reach (#336).
     */
    int countOlderThan(Entry cursor) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM trips WHERE " + OLDER_THAN_CURSOR,
                cursorArgs(cursor))) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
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
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long id = db.insertOrThrow("trips", null, row);
            // The copy carries the file's visit progress under its own new id;
            // the source record's marks are never touched (#132).
            for (String stopId : trip.visited) ItineraryVisitRows.set(db, id, stopId, true);
            // Same for the day layout (#35): written in this transaction, so
            // a failed layout write leaves no half-imported trip behind.
            ItineraryDayStore.writeImported(db, id, trip.days, trip.route);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    boolean updateRoute(long id, String expectedJson, ItineraryRoute edited) {
        if (id <= 0 || expectedJson == null || edited == null) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // Read the stored title under the same CAS guard (#459):
            // an explicitly given title (e.g. imported) must survive
            // a stop reorder, while the auto-generated stop summary
            // follows the edited route.
            String storedTitle;
            try (Cursor cursor = db.query("trips", new String[]{"title"},
                    "id = ? AND route_json = ? AND is_demo = 0",
                    new String[]{Long.toString(id), expectedJson},
                    null, null, null, "1")) {
                if (!cursor.moveToFirst()) return false;
                storedTitle = cursor.getString(0);
            }
            ItineraryRoute before = ItineraryRoute.parse(expectedJson);
            ContentValues row = new ContentValues();
            row.put("title", HistoryRouteSave.titleAfterEdit(storedTitle,
                before == null ? null : before.title(), edited.title()));
            row.put("route_json", edited.toJson());
            row.put("route_edited", 1);
            if (db.update("trips", row, "id = ? AND route_json = ? AND is_demo = 0",
                    new String[]{Long.toString(id), expectedJson}) != 1) return false;
            // A replaced stop must not regain an old check-in if it is later added back.
            ItineraryVisitRows.retain(db, id, edited);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    Set<String> visits(long id) {
        return ItineraryVisitRows.read(getReadableDatabase(), id);
    }

    Set<String> setVisited(long id, String expectedRoute, String stopId, boolean visited) {
        if (id <= 0 || expectedRoute == null || stopId == null) return null;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Entry saved = get(id);
            if (saved == null || saved.route == null || !expectedRoute.equals(saved.routeJson)
                    || saved.route.stops().stream().noneMatch(stop -> stopId.equals(stop.id))) return null;
            ItineraryVisitRows.set(db, id, stopId, visited);
            Set<String> result = ItineraryVisitRows.read(db, id);
            if (result.contains(stopId) != visited) throw new IllegalStateException("Visit not persisted");
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }

    /** Row reader shared with the one-statement export snapshot (#349);
     *  the first eight columns must stay in {@link #FIELDS} order. */
    static Entry read(Cursor c) {
        return read(c, false);
    }

    private static Entry read(Cursor c, boolean withSchedule) {
        boolean demo = c.getInt(4) == 1;
        String layout = withSchedule ? c.getString(8) : null;
        return new Entry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), demo, c.getLong(5),
            demo ? null : c.getString(6), c.getInt(7) == 1,
            withSchedule ? Boolean.valueOf(layout != null) : null, layout);
    }

    public static final class Entry {
        public final String title, preferences, snapshot;
        public final boolean demo;
        public final long createdAt, id;
        final String routeJson;
        final ItineraryRoute route;
        final boolean routeEdited;
        /** Null when the history read could not establish schedule presence. */
        final Boolean historyScheduled;
        final ItineraryDays historyLayout;

        /** Whether this trip opens as an editable map itinerary. */
        public boolean hasRoute() { return route != null; }

        /** Whether the route was edited after saving; the snapshot stays original. */
        public boolean routeEdited() { return routeEdited; }

        /** Whether a day layout is saved; null when unknown (#805). */
        public Boolean scheduled() { return historyScheduled; }

        /** Saved day labels in schedule order; empty without a layout. */
        public List<String> dayLabels() {
            if (historyLayout == null) return List.of();
            List<String> labels = new ArrayList<>();
            for (ItineraryDays.Day day : historyLayout.days)
                labels.add(day.name + (day.date == null ? ""
                    : " · " + ItineraryDays.dateLabel(day.date)));
            return List.copyOf(labels);
        }

        /** Stop names per saved day; empty without a layout. */
        public List<List<String>> dayStopNames() {
            if (historyLayout == null || route == null) return List.of();
            List<List<String>> groups = new ArrayList<>();
            for (ItineraryDays.Day day : historyLayout.days) {
                List<String> names = new ArrayList<>();
                for (String stopId : day.stopIds)
                    for (ItineraryRoute.Stop stop : route.stops())
                        if (stop.id.equals(stopId)) names.add(stop.name);
                groups.add(List.copyOf(names));
            }
            return List.copyOf(groups);
        }

        /** Current structured stop names in order; empty without a route. */
        public List<String> stopNames() {
            if (route == null) return List.of();
            List<String> names = new ArrayList<>();
            for (ItineraryRoute.Stop stop : route.stops()) names.add(stop.name);
            return List.copyOf(names);
        }

        ItineraryExchange.Trip forExchange() throws ItineraryExchange.BadFile {
            return forExchange(Set.of());
        }

        ItineraryExchange.Trip forExchange(Set<String> visited) throws ItineraryExchange.BadFile {
            return forExchange(visited, null);
        }

        ItineraryExchange.Trip forExchange(Set<String> visited, ItineraryDays days)
                throws ItineraryExchange.BadFile {
            if (routeJson != null && route == null) throw new ItineraryExchange.BadFile(ItineraryExchange.Problem.INVALID);
            // Only marks for stops still on the route travel; a stale mark for a
            // removed stop is local residue, not progress on this route.
            Set<String> marks = new HashSet<>();
            if (route != null && visited != null) {
                for (ItineraryRoute.Stop stop : route.stops()) {
                    if (visited.contains(stop.id)) marks.add(stop.id);
                }
            }
            return new ItineraryExchange.Trip(title, preferences, snapshot, demo, createdAt, routeEdited, route,
                marks, days);
        }

        public Entry(String title, String preferences, String snapshot, boolean demo, long createdAt) {
            this(0, title, preferences, snapshot, demo, createdAt, null, false);
        }

        /** Legacy account row as a history card; id is only its paging
         *  cursor (#351) — detail/export stay on the legacy extras. */
        Entry(long id, String title, String preferences, String snapshot, boolean demo,
              long createdAt) {
            this(id, title, preferences, snapshot, demo, createdAt, null, false);
        }

        private Entry(long id, String title, String preferences, String snapshot, boolean demo, long createdAt,
                String routeJson, boolean routeEdited) {
            this(id, title, preferences, snapshot, demo, createdAt, routeJson, routeEdited, null, null);
        }

        private Entry(long id, String title, String preferences, String snapshot, boolean demo, long createdAt,
                String routeJson, boolean routeEdited, Boolean historyScheduled, String historyLayout) {
            this.id = id;
            this.title = title; this.preferences = preferences; this.snapshot = snapshot;
            this.demo = demo; this.createdAt = createdAt;
            this.routeJson = routeJson;
            this.route = ItineraryRoute.parse(routeJson);
            this.routeEdited = routeEdited;
            this.historyScheduled = historyScheduled;
            this.historyLayout = historyLayout == null || route == null ? null
                : ItineraryDays.parse(historyLayout, route);
        }

        /** Local view of a route updateRoute() already committed, for when reading it back fails. */
        Entry withSavedRoute(ItineraryRoute saved) {
            // Same title rule as updateRoute (#459): the local view
            // after a committed edit must not rename a custom title
            // just because reading the row back failed.
            return new Entry(id, HistoryRouteSave.titleAfterEdit(title,
                    route == null ? null : route.title(), saved.title()),
                preferences, snapshot, demo, createdAt, saved.toJson(), true);
        }
    }
}
