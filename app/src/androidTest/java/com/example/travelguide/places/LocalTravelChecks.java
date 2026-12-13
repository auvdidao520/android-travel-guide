package com.example.travelguide.places;

import android.content.Context;
import android.content.ContentValues;
import android.os.Build;
import android.provider.MediaStore;
import android.graphics.Bitmap;
import android.net.Uri;

import com.amap.api.services.poisearch.PoiResultV2;
import com.example.travelguide.notes.NotesStore;
import com.example.travelguide.notes.NoteExchangePreviewChecks;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class LocalTravelChecks {
    public static void run(Context app) throws Exception {
        checkPoiResponse();
        String json = "{\"format\":\"travel-pins-v1\",\"coordinateSystem\":\"GCJ-02\","
            + "\"pins\":[{\"name\":\"西湖测试\",\"note\":\"本机样例\","
            + "\"latitude\":30.2407,\"longitude\":120.1488}]}";
        List<Place> pins = MapPinCodec.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        String pinId = pins.get(0).id;
        try (PlaceStore store = new PlaceStore(app, "qa-import")) {
            require(store.saveAll(pins) == 1, "import inserted one pin");
            require(store.saveAll(pins) == 0, "same import didn't duplicate");
        }
        try (PlaceStore store = new PlaceStore(app, "qa-import")) {
            Place stored = store.list().get(0);
            require(store.list().size() == 1 && stored.id.equals(pinId) && stored.latitude == 30.2407,
                "pin reopened with original id and coordinates");
        }

        if (Build.VERSION.SDK_INT < 29) throw new IllegalStateException("Photo fixture requires API 29+");
        ContentValues media = new ContentValues();
        media.put(MediaStore.Images.Media.DISPLAY_NAME, "qa-note-" + System.nanoTime() + ".png");
        media.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        media.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/TravelGuide-QA");
        media.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri photo = app.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, media);
        require(photo != null, "real Android content URI created");
        String id = NotesStore.newId();
        String photoId;
        try {
            Bitmap bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0xff5470ae);
            try (OutputStream out = app.getContentResolver().openOutputStream(photo)) {
                require(out != null && bitmap.compress(Bitmap.CompressFormat.PNG, 100, out), "test fixture created");
            } finally {
                bitmap.recycle();
            }
            try (NotesStore notes = new NotesStore(app)) {
                photoId = notes.importPhoto(photo);
                notes.save(id, false, "西湖测试", "一次离线图文验收", new NotesStore.Pin(pinId, "西湖测试"),
                    Collections.singletonList(photoId));
            }
            NoteExchangePreviewChecks.roundTrip(app, id);
            try (NotesStore notes = new NotesStore(app)) {
                NotesStore.Note reopened = notes.find(id);
                require(reopened != null && pinId.equals(reopened.pin.id), "note pin links by id");
                Bitmap loaded = notes.loadPreview(photoId, 120);
                require(loaded != null && loaded.getWidth() == 16, "private copy survives reopen");
                if (loaded != null) loaded.recycle();
                notes.delete(id);
                require(notes.find(id) == null, "note removed");
            }
        } finally {
            app.getContentResolver().delete(photo, null, null); // CI test inserted this disposable row.
        }
    }

    // #782: a missing SDK response is retryable, not a successful empty list.
    private static void checkPoiResponse() {
        try {
            PoiSearch.fromResponse(null, PoiSearch.Category.SIGHT);
            throw new AssertionError("missing POI response accepted as success");
        } catch (IllegalStateException expected) {
            // PlacesActivity handles this as a failed search.
        }
        PoiResultV2 empty = PoiResultV2.createPagedResult(null, null, 0, new ArrayList<>());
        require(PoiSearch.fromResponse(empty, PoiSearch.Category.SIGHT).isEmpty(),
            "a successful zero-match search stays empty");
    }

    private static void require(boolean ok, String condition) {
        if (!ok) throw new AssertionError(condition);
    }
}
