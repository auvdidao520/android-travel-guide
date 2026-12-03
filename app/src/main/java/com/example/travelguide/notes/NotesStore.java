package com.example.travelguide.notes;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.AtomicFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A device-local journal shared by the app's guest screens. Never call from the UI thread. */
public final class NotesStore extends SQLiteOpenHelper implements AutoCloseable {
    public static final int MAX_PHOTOS = NoteExchange.MAX_PHOTOS;
    public static final int MAX_TITLE = NoteExchange.MAX_TITLE;
    public static final int MAX_BODY = NoteExchange.MAX_BODY;
    private static final int MAX_IMAGE = 1440;
    private static final long ORPHAN_AGE = 24L * 60 * 60 * 1000;
    private static final String[] NOTE_COLUMNS =
            {"id", "title", "body", "pin_id", "pin_label", "created_at", "updated_at",
                    "imported", "received_place"};
    private final Context context;

    public NotesStore(Context context) {
        super(context.getApplicationContext(), "travel_notes.db", null, 2);
        this.context = context.getApplicationContext();
    }

    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE notes (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL,"
                + " body TEXT NOT NULL, pin_id TEXT, pin_label TEXT, created_at INTEGER NOT NULL,"
                + " updated_at INTEGER NOT NULL, CHECK ((pin_id IS NULL) = (pin_label IS NULL)))");
        db.execSQL("CREATE TABLE note_photos (id TEXT PRIMARY KEY NOT NULL,"
                + " note_id TEXT NOT NULL REFERENCES notes(id) ON DELETE CASCADE,"
                + " position INTEGER NOT NULL CHECK(position BETWEEN 0 AND 5),"
                + " UNIQUE(note_id, position))");
        db.execSQL("CREATE INDEX notes_updated ON notes(updated_at DESC, id DESC)");
        addExchangeColumns(db);
    }

    private static void addExchangeColumns(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE notes ADD COLUMN imported INTEGER NOT NULL DEFAULT 0"
                + " CHECK(imported IN (0, 1) AND (imported = 0 OR pin_id IS NULL))");
        db.execSQL("ALTER TABLE notes ADD COLUMN received_place TEXT"
                + " CHECK(received_place IS NULL OR imported = 1)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) {
            addExchangeColumns(db);
            return;
        }
        throw new IllegalStateException("No journal migration from " + oldVersion + " to " + newVersion);
    }

    public static String newId() { return UUID.randomUUID().toString(); }

    public List<Note> list() {
        List<Note> result = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().query("notes", NOTE_COLUMNS,
                null, null, null, null, "updated_at DESC, id DESC")) {
            while (rows.moveToNext()) result.add(read(rows, Collections.emptyList()));
        }
        return result;
    }

    public Note find(String id) {
        requireId(id);
        SQLiteDatabase db = getReadableDatabase();
        db.beginTransaction();
        try (Cursor row = db.query("notes", NOTE_COLUMNS, "id=?", new String[]{id}, null, null, null)) {
            Note note = row.moveToFirst() ? read(row, photoIds(db, id)) : null;
            db.setTransactionSuccessful();
            return note;
        } finally {
            db.endTransaction();
        }
    }

    /** Commits note and ordered photo references together. Caller retains a stable UUID for retries. */
    public void save(String id, String title, String body, Pin pin, List<String> photos) throws IOException {
        save(id, title, body, pin, photos, false, null);
    }

    private void save(String id, String title, String body, Pin pin, List<String> photos,
                      boolean imported, String receivedPlace) throws IOException {
        requireId(id);
        if (title == null || body == null || title.length() > MAX_TITLE || body.length() > MAX_BODY) {
            throw new IllegalArgumentException("笔记内容超出长度限制。");
        }
        title = title.trim();
        body = body.trim();
        if (title.isEmpty() && body.isEmpty() && photos.isEmpty()) {
            throw new IllegalArgumentException("写一点内容或添加照片再保存。");
        }
        if (photos.size() > MAX_PHOTOS || new HashSet<>(photos).size() != photos.size()) {
            throw new IllegalArgumentException("每篇笔记最多添加六张照片。");
        }

        SQLiteDatabase db = getWritableDatabase();
        List<String> previouslyAttached;
        db.beginTransaction();
        try {
            for (String photoId : photos) {
                if (!photoFile(photoId).isFile()) throw new IOException("找不到已选照片。");
            }
            previouslyAttached = photoIds(db, id);
            ContentValues values = new ContentValues();
            values.put("title", title);
            values.put("body", body);
            values.put("pin_id", pin == null ? null : pin.id);
            values.put("pin_label", pin == null ? null : pin.label);
            values.put("imported", imported ? 1 : 0);
            values.put("received_place", receivedPlace);
            long now = System.currentTimeMillis();
            values.put("updated_at", now);
            if (imported || db.update("notes", values, "id=? AND imported=0", new String[]{id}) == 0) {
                values.put("id", id);
                values.put("created_at", now);
                db.insertOrThrow("notes", null, values);
            }
            db.delete("note_photos", "note_id=?", new String[]{id});
            for (int i = 0; i < photos.size(); i++) {
                ContentValues edge = new ContentValues();
                edge.put("id", photos.get(i));
                edge.put("note_id", id);
                edge.put("position", i);
                db.insertOrThrow("note_photos", null, edge);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        Set<String> retained = new HashSet<>(photos);
        for (String old : previouslyAttached) {
            if (!retained.contains(old)) cleanupPhoto(old);
        }
    }

    public void delete(String id) {
        requireId(id);
        SQLiteDatabase db = getWritableDatabase();
        List<String> removed;
        db.beginTransaction();
        try {
            removed = photoIds(db, id);
            db.delete("notes", "id=?", new String[]{id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        for (String photo : removed) cleanupPhoto(photo);
    }

    private void cleanupPhoto(String id) {
        try {
            deleteUnattachedPhoto(id);
        } catch (RuntimeException ignored) {
            // Journal changes already committed; the orphan scan retries cleanup.
        }
    }

    private static List<String> photoIds(SQLiteDatabase db, String noteId) {
        List<String> result = new ArrayList<>();
        try (Cursor rows = db.query("note_photos", new String[]{"id"}, "note_id=?",
                new String[]{noteId}, null, null, "position")) {
            while (rows.moveToNext()) result.add(rows.getString(0));
        }
        return result;
    }

    public String importPhoto(Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) {
            throw new IOException("请从系统照片选择器中选择图片。");
        }
        return savePrivatePhoto(decode(uri));
    }

    /** Validates the complete exchange before saving a new, independently identified local copy. */
    void importNote(NoteExchange.Payload data) throws IOException {
        List<String> staged = new ArrayList<>();
        boolean saved = false;
        try {
            for (byte[] photo : data.photos) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(photo, 0, photo.length, bounds);
                if (!"image/jpeg".equals(bounds.outMimeType) || bounds.outWidth <= 0 || bounds.outHeight <= 0
                        || Math.max(bounds.outWidth, bounds.outHeight) > NoteExchange.MAX_PHOTO_EDGE) {
                    throw new IOException("游记照片应为不大于 960 像素的 JPEG。");
                }
                Bitmap decoded = BitmapFactory.decodeByteArray(photo, 0, photo.length);
                if (decoded == null) throw new IOException("无法读取游记照片。");
                staged.add(savePrivatePhoto(decoded));
            }
            save(newId(), data.title, data.body, null, staged, true,
                    data.place == null || data.place.trim().isEmpty() ? null : data.place.trim());
            saved = true;
        } finally {
            if (!saved) for (String photo : staged) cleanupPhoto(photo);
        }
    }

    byte[] exportNote(String id) throws IOException {
        Note note = find(id);
        if (note == null) throw new IOException("这条笔记已不存在。");
        List<byte[]> photos = new ArrayList<>();
        for (String photoId : note.photoIds) {
            // The decoder's power-of-two sampling stays at or below twice this requested value.
            Bitmap photo = loadPreview(photoId, NoteExchange.MAX_PHOTO_EDGE / 2);
            if (photo == null) throw new IOException("未找到游记中的一张照片。");
            try {
                int edge = Math.max(photo.getWidth(), photo.getHeight());
                if (edge > NoteExchange.MAX_PHOTO_EDGE) {
                    Bitmap fitted = Bitmap.createScaledBitmap(photo,
                            Math.max(1, (int) ((long) photo.getWidth() * NoteExchange.MAX_PHOTO_EDGE / edge)),
                            Math.max(1, (int) ((long) photo.getHeight() * NoteExchange.MAX_PHOTO_EDGE / edge)),
                            true);
                    if (fitted != photo) photo.recycle();
                    photo = fitted;
                }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                for (int quality : new int[]{86, 65, 45, 30}) {
                    bytes.reset();
                    if (!photo.compress(Bitmap.CompressFormat.JPEG, quality, bytes)) {
                        throw new IOException("无法导出游记照片。");
                    }
                    if (bytes.size() <= NoteExchange.MAX_PHOTO_BYTES) break;
                }
                byte[] encoded = bytes.toByteArray();
                NoteExchange.validateJpeg(encoded);
                photos.add(encoded);
            } finally {
                photo.recycle();
            }
        }
        return NoteExchange.write(new NoteExchange.Payload(note.title, note.body,
                note.pin == null ? note.receivedPlace : note.pin.label, photos));
    }

    /** Takes ownership of bitmap, always recycling after writing a metadata-free private JPEG. */
    private String savePrivatePhoto(Bitmap bitmap) throws IOException {
        try {
            File directory = directory();
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
                throw new IOException("无法保存照片。");
            }
            String id = newId();
            AtomicFile file = new AtomicFile(photoFile(id));
            FileOutputStream stream = file.startWrite();
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream)) {
                    throw new IOException("无法处理选中的图片。");
                }
                file.finishWrite(stream);
                if (!file.getBaseFile().isFile()) throw new IOException("无法保存照片。");
            } catch (IOException | RuntimeException e) {
                file.failWrite(stream);
                throw e;
            }
            return id;
        } finally {
            bitmap.recycle();
        }
    }

    public Bitmap loadPreview(String photoId, int maxEdge) {
        File file = photoFile(photoId);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(Math.max(bounds.outWidth, bounds.outHeight), Math.max(1, maxEdge));
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    /** Skips referenced photos; safe to call after abandoning either a new or existing note. */
    public void deleteUnattachedPhoto(String id) {
        File file = photoFile(id);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor row = db.query("note_photos", new String[]{"id"}, "id=?", new String[]{id},
                null, null, null)) {
            if (!row.moveToFirst()) new AtomicFile(file).delete();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void pruneAbandonedPhotos() {
        File[] files = directory().listFiles();
        if (files == null) return;
        final long cutoff = System.currentTimeMillis() - ORPHAN_AGE;
        for (File file : files) {
            String name = file.getName();
            if (file.lastModified() >= cutoff) continue;
            String baseName = name.endsWith(".new") || name.endsWith(".bak")
                    ? name.substring(0, name.length() - 4) : name;
            if (!baseName.endsWith(".jpg")) continue;
            String id = baseName.substring(0, baseName.length() - 4);
            if (validId(id)) deleteUnattachedPhoto(id);
        }
    }

    private Bitmap decode(Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream stream = open(uri)) {
            BitmapFactory.decodeStream(stream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("无法读取选中的图片。");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(Math.max(bounds.outWidth, bounds.outHeight), MAX_IMAGE);
        Bitmap bitmap;
        try (InputStream stream = open(uri)) {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        }
        if (bitmap == null) throw new IOException("无法读取选中的图片。");
        int edge = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (edge > MAX_IMAGE) {
            Bitmap resized = Bitmap.createScaledBitmap(bitmap,
                    Math.max(1, (int) ((long) bitmap.getWidth() * MAX_IMAGE / edge)),
                    Math.max(1, (int) ((long) bitmap.getHeight() * MAX_IMAGE / edge)), true);
            if (resized != bitmap) bitmap.recycle();
            bitmap = resized;
        }
        return "image/jpeg".equals(bounds.outMimeType) ? orientJpeg(uri, bitmap) : bitmap;
    }

    private Bitmap orientJpeg(Uri uri, Bitmap source) {
        int orientation;
        try (InputStream stream = open(uri)) {
            orientation = new ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException e) {
            return source; // The decoded image is usable even without EXIF.
        }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90);
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(-90);
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(-90); break;
            default: return source;
        }
        Bitmap corrected = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
        if (corrected != source) source.recycle();
        return corrected;
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream stream = context.getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("无法读取选中的图片。");
        return stream;
    }

    private static int sampleSize(int edge, int target) {
        int sample = 1;
        while ((long) edge / sample > (long) target * 2) sample *= 2;
        return sample;
    }

    private File directory() { return new File(context.getFilesDir(), "travel-note-photos"); }

    private File photoFile(String id) {
        requireId(id);
        return new File(directory(), id + ".jpg");
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    private static void requireId(String id) {
        if (!validId(id)) throw new IllegalArgumentException("无效的笔记文件标识。");
    }

    private static Note read(Cursor row, List<String> photos) {
        return new Note(row.getString(0), row.getString(1), row.getString(2),
                row.isNull(3) ? null : new Pin(row.getString(3), row.getString(4)),
                row.getLong(5), row.getLong(6), photos, row.getInt(7) != 0, row.getString(8));
    }

    public static final class Pin {
        public final String id;
        public final String label;

        public Pin(String id, String label) {
            if (id == null || label == null) throw new IllegalArgumentException("无效地点。");
            this.id = id.trim();
            this.label = label.trim();
            if (this.id.isEmpty() || this.id.length() > 200 || this.label.isEmpty()
                    || this.label.length() > 120) throw new IllegalArgumentException("无效地点。");
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Pin)) return false;
            Pin pin = (Pin) other;
            return id.equals(pin.id) && label.equals(pin.label);
        }

        @Override public int hashCode() { return 31 * id.hashCode() + label.hashCode(); }
    }

    public static final class Note {
        public final String id;
        public final String title;
        public final String body;
        public final Pin pin;
        public final long createdAt;
        public final long updatedAt;
        public final List<String> photoIds;
        public final boolean imported;
        public final String receivedPlace;

        Note(String id, String title, String body, Pin pin, long createdAt, long updatedAt,
                List<String> photoIds, boolean imported, String receivedPlace) {
            this.id = id;
            this.title = title;
            this.body = body;
            this.pin = pin;
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
            this.photoIds = Collections.unmodifiableList(new ArrayList<>(photoIds));
            this.imported = imported;
            this.receivedPlace = receivedPlace;
        }
    }
}
