package com.example.travelguide.places;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

final class PlaceStore extends SQLiteOpenHelper {
    private static final String TABLE = "saved_places";
    private final String account;

    PlaceStore(Context context, String account) {
        super(context, "travel_saved_places.db", null, 1);
        if (account == null || account.trim().isEmpty()) throw new IllegalArgumentException("account_id required");
        this.account = account;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE saved_places (account_id TEXT NOT NULL COLLATE BINARY, "
                + "poi_id TEXT NOT NULL COLLATE BINARY, place_json TEXT NOT NULL, saved_at INTEGER NOT NULL, "
                + "PRIMARY KEY(account_id, poi_id))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("No places migration " + oldVersion + " to " + newVersion);
    }

    boolean save(Place place) throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        // Only local markers need the semantic dedupe scan; saving a
        // network POI keeps the plain id-conflict path.
        return insert(db, place,
            MapPinCodec.isLocalMarker(place) ? list(db) : List.of());
    }

    int saveAll(List<Place> places) throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int inserted = 0;
            // Existing rows are read once inside the transaction so a
            // re-imported pre-upgrade marker dedupes against the row
            // already stored, not only against its own new id (#327).
            List<Place> existing = places.stream().anyMatch(
                MapPinCodec::isLocalMarker)
                ? list(db) : new ArrayList<>();
            for (Place place : places) {
                if (insert(db, place, existing)) {
                    inserted++;
                    existing.add(place);
                }
            }
            db.setTransactionSuccessful();
            return inserted;
        } finally {
            db.endTransaction();
        }
    }

    private boolean insert(SQLiteDatabase db, Place place, List<Place> existing)
            throws JSONException {
        if (place.id.trim().isEmpty()) throw new IllegalArgumentException("poi_id required");
        // Same local marker under a different id generation (the
        // pre-#219 raw-name hash vs the cleaned-name hash) is already
        // saved: keep the original row and its id (#327).
        for (Place stored : existing)
            if (MapPinCodec.sameMarker(stored, place)) return false;
        ContentValues values = new ContentValues();
        values.put("account_id", account);
        values.put("poi_id", place.id);
        values.put("place_json", place.json().toString());
        values.put("saved_at", System.currentTimeMillis());
        if (db.insertWithOnConflict(TABLE, null, values,
                SQLiteDatabase.CONFLICT_IGNORE) != -1) return true;
        // Already saved. A local marker keeps its original row (the
        // sameMarker rule above, #327); a network POI re-saved from
        // a fresh search refreshes its stored fields instead of
        // freezing the first save's hours/address/photos (#814).
        // saved_at stays, so the list order does not jump, and the
        // caller still hears "already existed", not "newly saved".
        if (!MapPinCodec.isLocalMarker(place)) {
            ContentValues refresh = new ContentValues();
            refresh.put("place_json", place.json().toString());
            db.update(TABLE, refresh, "account_id = ? AND poi_id = ?",
                new String[]{account, place.id});
        }
        return false;
    }

    List<Place> list() throws JSONException {
        return list(getReadableDatabase());
    }

    private List<Place> list(SQLiteDatabase db) throws JSONException {
        List<Place> results = new ArrayList<>();
        try (Cursor cursor = db.query(TABLE, new String[]{"place_json"},
                "account_id = ?", new String[]{account}, null, null, "saved_at DESC, poi_id ASC")) {
            while (cursor.moveToNext()) {
                Place place = Place.fromSaved(new JSONObject(cursor.getString(0)));
                // Keep old sample rows intact, but never present them as saved destinations.
                if (!place.demo) results.add(place);
            }
        }
        return results;
    }
}
