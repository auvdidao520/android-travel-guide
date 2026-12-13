package com.example.travelguide.notes;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

import com.example.travelguide.OrientedBitmap;

/** A device-local journal shared by the app's guest screens. Never call from the UI thread. */
public final class NotesStore extends SQLiteOpenHelper implements AutoCloseable {
    public static final int MAX_PHOTOS = NoteRules.MAX_PHOTOS;
    public static final int MAX_TITLE = NoteRules.MAX_TITLE;
    public static final int MAX_BODY = NoteRules.MAX_BODY;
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

    /** Exact total plus newest previews from one read (#840). */
    public static final class Preview {
        public final int total;
        public final List<Note> recent;

        private Preview(int total, List<Note> recent) {
            this.total = total;
            this.recent = recent;
        }
    }

    /**
     * The 「我的」 preview snapshot (#840): the exact total and the
     * newest {@code limit} notes from a single statement, in the
     * same order as {@link #list()}. Bodies past the limit are
     * never read, so opening the notebook no longer waits behind
     * copying every old note.
     */
    public Preview preview(int limit) {
        int capped = Math.max(0, limit);
        List<Note> recent = new ArrayList<>();
        int total = 0;
        String sql = "SELECT " + String.join(", ", NOTE_COLUMNS)
                + ", (SELECT COUNT(*) FROM notes) FROM notes"
                + " ORDER BY updated_at DESC, id DESC LIMIT ?";
        try (Cursor rows = getReadableDatabase().rawQuery(sql,
                new String[]{Integer.toString(capped)})) {
            while (rows.moveToNext()) {
                total = rows.getInt(NOTE_COLUMNS.length);
                recent.add(read(rows, Collections.emptyList()));
            }
        }
        if (recent.isEmpty() && capped == 0) {
            try (Cursor rows = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM notes", null)) {
                if (rows.moveToFirst()) total = rows.getInt(0);
            }
        }
        return new Preview(total, recent);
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

    /** The note being saved was already deleted; it must not be resurrected. */
    public static final class DeletedException extends IOException {
        DeletedException() { super("此游记已删除。"); }
    }

    /**
     * Commits note and ordered photo references together. Caller retains a
     * stable UUID for retries. {@code existing} marks a note that was read
     * back from the store: if its row is gone it was deleted, and saving
     * fails with {@link DeletedException} instead of re-inserting the id.
     */
    public void save(String id, boolean existing, String title, String body, Pin pin,
                     List<String> photos) throws IOException {
        save(id, existing, new NoteRules.Content(title, body, photos.size()), pin, photos,
                false, null);
    }

    private void save(String id, boolean existing, NoteRules.Content content, Pin pin,
                      List<String> photos, boolean imported, String receivedPlace)
            throws IOException {
        requireId(id);
        if (new HashSet<>(photos).size() != photos.size()) {
            throw new IllegalArgumentException("同一张照片不能重复添加。");
        }

        SQLiteDatabase db = getWritableDatabase();
        List<String> previouslyAttached;
        db.beginTransaction();
        try {
            for (String photoId : photos) {
                if (!photoFile(photoId).isFile()) throw new IOException("找不到已选照片。");
            }
            previouslyAttached = photoIds(db, id);
            if (!imported) {
                // Confirming a save that already landed (#603): a
                // restored pending save replays the same id and
                // content, and rewriting it would move updated_at
                // -- the card date and recent order -- to the
                // recovery moment. Identical content is already the
                // stored truth, so commit without touching the row
                // or its photo edges; a real edit falls through and
                // updates updated_at as before. Imported copies use
                // a fresh id and never take this path.
                try (Cursor row = db.query("notes", NOTE_COLUMNS, "id=?",
                        new String[]{id}, null, null, null)) {
                    if (row.moveToFirst() && row.getInt(7) == 0
                            && NoteRules.unchanged(row.getString(1), row.getString(2),
                                    row.isNull(3) ? null : row.getString(3),
                                    row.isNull(4) ? null : row.getString(4),
                                    previouslyAttached,
                                    content.title, content.body,
                                    pin == null ? null : pin.id,
                                    pin == null ? null : pin.label,
                                    photos)) {
                        db.setTransactionSuccessful();
                        return;
                    }
                }
            }
            ContentValues values = new ContentValues();
            values.put("title", NoteRules.cleaned(content.title));
            values.put("body", NoteRules.cleaned(content.body));
            values.put("pin_id", pin == null ? null : pin.id);
            values.put("pin_label", pin == null ? null : pin.label);
            values.put("imported", imported ? 1 : 0);
            values.put("received_place", receivedPlace);
            long now = System.currentTimeMillis();
            values.put("updated_at", now);
            int updated = imported ? 0
                    : db.update("notes", values, "id=? AND imported=0", new String[]{id});
            switch (NoteRules.write(existing, updated)) {
                case GONE:
                    throw new DeletedException();
                case INSERT:
                    values.put("id", id);
                    values.put("created_at", now);
                    db.insertOrThrow("notes", null, values);
                    break;
                case UPDATE:
                    break;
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
        previouslyAttached.removeAll(photos);
        cleanupPhotos(previouslyAttached);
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
        cleanupPhotos(removed);
    }

    void cleanupPhotos(Iterable<String> photos) {
        for (String id : photos) {
            try {
                deleteUnattachedPhoto(id);
            } catch (RuntimeException ignored) {
                // A cleanup failure must not interrupt remaining files; the orphan scan retries.
            }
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

    /**
     * SHA-256 of a private photo copy's bytes, or null when it cannot be
     * read. The same source file re-picked later decodes and re-encodes
     * to the same copy, so this fingerprint recognises it without ever
     * storing the source URI (#220). Never call from the UI thread.
     */
    String photoFingerprint(String id) {
        try (InputStream stream = new FileInputStream(photoFile(id))) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            for (int n; (n = stream.read(buffer)) != -1;) digest.update(buffer, 0, n);
            StringBuilder hex = new StringBuilder(64);
            for (byte value : digest.digest()) {
                hex.append(Character.forDigit((value >> 4) & 0xf, 16));
                hex.append(Character.forDigit(value & 0xf, 16));
            }
            return hex.toString();
        } catch (IOException | RuntimeException | NoSuchAlgorithmException unreadable) {
            return null;
        }
    }

    interface PhotoSource {
        Bitmap load(int index) throws IOException;
    }

    /** Stores an independent, read-only copy. Owns staged-photo cleanup with the database write. */
    void saveReceived(NoteRules.Content content, String place, PhotoSource photos)
            throws IOException {
        List<String> staged = new ArrayList<>();
        boolean saved = false;
        try {
            for (int i = 0; i < content.photoCount; i++) staged.add(savePrivatePhoto(photos.load(i)));
            save(newId(), false, content, null, staged, true,
                    place == null || place.trim().isEmpty() ? null : place.trim());
            saved = true;
        } finally {
            if (!saved) cleanupPhotos(staged);
        }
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

    /**
     * Deletes copied photos older than 24h that no saved note
     * references. {@code keepIds} are photos a restored draft or a
     * pending save still references (#226): they may be over 24h old
     * without ever having been written into the note table, and must
     * not be pruned from under the editor that just restored them.
     */
    public void pruneAbandonedPhotos(java.util.Set<String> keepIds) {
        File[] files = directory().listFiles();
        if (files == null) return;
        final long cutoff = System.currentTimeMillis() - ORPHAN_AGE;
        for (File file : files) {
            String id = OrphanPhotoPrune.candidateId(
                    file.getName(), file.lastModified(), cutoff, keepIds);
            if (id != null) deleteUnattachedPhoto(id);
        }
    }

    private Bitmap decode(Uri uri) throws IOException {
        // Neither read uses try-with-resources (#670): a provider
        // stream that throws only from close() must not discard
        // bounds or pixels already decoded -- the photo is usable,
        // PNG included. Opening still propagates, and the bounds /
        // null-bitmap checks below still reject a real decode
        // failure, close behaviour notwithstanding.
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream stream = open(uri);
        try {
            BitmapFactory.decodeStream(stream, null, bounds);
        } finally {
            try { stream.close(); }
            catch (IOException ignoredClose) { /* Bounds stand. */ }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("无法读取选中的图片。");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(Math.max(bounds.outWidth, bounds.outHeight), MAX_IMAGE);
        Bitmap bitmap;
        stream = open(uri);
        try {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        } finally {
            try { stream.close(); }
            catch (IOException ignoredClose) { /* Decoded bitmap stands. */ }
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
        // Keep the corrected bitmap in a variable, not a return value
        // inside try-with-resources (#630): orientation recycles the
        // source, so if the provider stream then fails only on
        // close(), discarding the corrected result and falling back
        // to the source would hand back a recycled bitmap that can
        // no longer be compressed. Failing to open the EXIF stream
        // still falls back to the decoded image as-is.
        Bitmap oriented = source;
        try {
            InputStream stream = open(uri);
            try {
                oriented = OrientedBitmap.fromJpeg(source, stream);
            } finally {
                try { stream.close(); }
                catch (IOException ignoredClose) { /* Corrected bitmap stands. */ }
            }
        } catch (IOException e) {
            return oriented;
        }
        return oriented;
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
                    || !NoteRules.validText(this.label, NoteRules.MAX_PLACE)) throw new IllegalArgumentException("无效地点。");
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
