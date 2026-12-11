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
        return insert(getWritableDatabase(), place);
    }

    int saveAll(List<Place> places) throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int inserted = 0;
            for (Place place : places) if (insert(db, place)) inserted++;
            db.setTransactionSuccessful();
            return inserted;
        } finally {
            db.endTransaction();
        }
    }

    private boolean insert(SQLiteDatabase db, Place place) throws JSONException {
        if (place.id.trim().isEmpty()) throw new IllegalArgumentException("poi_id required");
        ContentValues values = new ContentValues();
        values.put("account_id", account);
        values.put("poi_id", place.id);
        values.put("place_json", place.json().toString());
        values.put("saved_at", System.currentTimeMillis());
        return db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    List<Place> list() throws JSONException { return list(null); }

    List<Place> list(int limit) throws JSONException {
        if (limit < 1) throw new IllegalArgumentException("Invalid places limit");
        return list(Integer.toString(limit));
    }

    private List<Place> list(String limit) throws JSONException {
        List<Place> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(TABLE, new String[]{"place_json"},
                "account_id = ?", new String[]{account}, null, null, "saved_at DESC, poi_id ASC", limit)) {
            while (cursor.moveToNext()) results.add(Place.fromSaved(new JSONObject(cursor.getString(0))));
        }
        return results;
    }
}
