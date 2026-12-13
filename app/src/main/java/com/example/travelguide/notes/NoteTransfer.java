package com.example.travelguide.notes;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.example.travelguide.OrientedBitmap;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Coordinates the portable note format and private storage, off the UI thread. */
final class NoteTransfer {
    /**
     * The file validated but writing it to this device failed (#361).
     * Distinct from a malformed file so the UI can advise checking
     * storage and retrying instead of asking for another file.
     */
    static final class SaveFailed extends IOException {
        SaveFailed(Throwable cause) { super("未能保存到本机。", cause); }
    }

    /** A photo inside the file is not a supported JPEG: invalid file, not a write failure. */
    private static final class InvalidPhoto extends IOException {
        InvalidPhoto(String message) { super(message); }
    }

    private static final long STAGE_MAX_AGE = 24L * 60 * 60 * 1000;
    private final Context app;

    NoteTransfer(Context context) {
        app = context.getApplicationContext();
    }

    void importFrom(Uri source) throws IOException {
        InputStream input;
        try {
            input = app.getContentResolver().openInputStream(source);
        } catch (IOException | RuntimeException cannotOpen) {
            // The provider refused or vanished before any byte was
            // read (#467): a read failure, not an invalid file.
            throw new NoteExchange.ReadFailed(cannotOpen);
        }
        if (input == null) throw new NoteExchange.ReadFailed("无法打开游记。");
        // Read and close the provider stream completely before
        // committing (#399): a close() failure after a complete,
        // validated read is cleanup noise, and must never surface
        // after saveReceived() as a false "未能导入" that invites a
        // duplicate retry. A genuine read failure still throws here,
        // before anything is saved.
        saveReceived(NoteExchange.readAndClose(input));
    }

    void importFrom(InputStream input) throws IOException {
        // Phase one validates the file itself; malformed content keeps
        // the plain IOException the UI reports as an invalid file
        // (#361), while a provider read failure propagates as
        // NoteExchange.ReadFailed (#467).
        saveReceived(NoteExchange.read(input));
    }

    private void saveReceived(NoteExchange.Payload data) throws IOException {
        // Phase two writes to this device. Anything failing here --
        // photo staging, the database write -- is a local save
        // failure, not evidence the file is bad (#361). Photo
        // decoding still validates file content, so InvalidPhoto
        // passes through unwrapped.
        try (NotesStore store = new NotesStore(app)) {
            store.saveReceived(data.content, data.place,
                    index -> decode(data.photo(index)));
        } catch (InvalidPhoto invalid) {
            throw invalid;
        } catch (IOException | RuntimeException failed) {
            throw new SaveFailed(failed);
        }
    }

    private static Bitmap decode(byte[] photo) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(photo, 0, photo.length, bounds);
        if (!"image/jpeg".equals(bounds.outMimeType) || bounds.outWidth <= 0 || bounds.outHeight <= 0
                || Math.max(bounds.outWidth, bounds.outHeight) > NoteExchange.MAX_PHOTO_EDGE) {
            throw new InvalidPhoto("游记照片应为不大于 960 像素的 JPEG。");
        }
        Bitmap decoded = BitmapFactory.decodeByteArray(photo, 0, photo.length);
        if (decoded == null) throw new InvalidPhoto("无法读取游记照片。");
        // A received JPEG may rely on its EXIF orientation tag (a
        // portrait shot stored as landscape pixels). Saving re-encodes
        // without metadata, so apply the correction to the pixels
        // first, exactly as the local picker does (#404). No tag means
        // no rotation; an unreadable tag keeps the decoded image.
        return OrientedBitmap.fromJpeg(decoded, new ByteArrayInputStream(photo));
    }

    /** Fully prepares a private snapshot before the picker is allowed to create a destination. */
    String prepareExport(String noteId) throws IOException {
        byte[] data;
        try (NotesStore store = new NotesStore(app)) {
            data = encode(store, noteId);
        }
        File directory = stagingDirectory();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("无法准备导出。");
        }
        String token = UUID.randomUUID().toString();
        File file = stage(token);
        boolean complete = false;
        try {
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(data);
            }
            complete = true;
            return token;
        } finally {
            if (!complete) discard(token);
        }
    }

    void writePrepared(String token, Uri destination) throws IOException {
        transferPrepared(token, () -> app.getContentResolver().openOutputStream(destination, "wt"));
    }

    interface Destination {
        OutputStream open() throws IOException;
    }

    void transferPrepared(String token, Destination destination) throws IOException {
        // A token prepared by an older build may still sit in the
        // legacy cache location; read it from there rather than
        // stranding the document the picker already created (#730).
        File source = stage(token);
        if (!source.isFile()) {
            File legacy = new File(legacyStagingDirectory(), token);
            if (legacy.isFile()) source = legacy;
        }
        try (InputStream input = new FileInputStream(source)) {
            // Keep the private snapshot separate from the external destination.
            // A picker may return an existing document; never delete that URI on write failure.
            try (OutputStream output = destination.open()) {
                if (output == null) throw new IOException("无法打开导出文件。");
                byte[] buffer = new byte[8192];
                int size;
                while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
            }
        } finally {
            discard(token);
        }
    }

    void discard(String token) {
        if (!validToken(token)) return;
        stage(token).delete();
        new File(legacyStagingDirectory(), token).delete();
    }

    void prune(String retainedToken) {
        long cutoff = System.currentTimeMillis() - STAGE_MAX_AGE;
        for (File directory : new File[] {stagingDirectory(),
                legacyStagingDirectory()}) {
            File[] files = directory.listFiles();
            if (files == null) continue;
            for (File file : files) {
                String name = file.getName();
                if (!name.equals(retainedToken) && validToken(name)
                        && file.lastModified() < cutoff) {
                    discard(name);
                }
            }
        }
    }

    /**
     * Where a prepared snapshot waits for the user to confirm a
     * destination. Not the cache directory (#730): Android may
     * reclaim cache while the system save picker is open, and the
     * snapshot is the only copy of what the user confirmed -- losing
     * it left the picker's new document at 0 bytes. Private files
     * storage is not reclaimed; discard/prune still bound its life.
     */
    private File stagingDirectory() { return new File(app.getFilesDir(), "note-exports"); }

    /** Pre-#730 cache location, read/discarded/pruned for old tokens. */
    private File legacyStagingDirectory() {
        return new File(app.getCacheDir(), "note-exports");
    }

    private File stage(String token) {
        if (!validToken(token)) throw new IllegalArgumentException("Invalid note export token");
        return new File(stagingDirectory(), token);
    }

    private static boolean validToken(String token) {
        return token != null && token.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    private static byte[] encode(NotesStore store, String id) throws IOException {
        NotesStore.Note note = store.find(id);
        if (note == null) throw new IOException("这条笔记已不存在。");
        List<byte[]> photos = new ArrayList<>();
        for (String photoId : note.photoIds) {
            // The decoder's power-of-two sampling stays at or below twice this requested value.
            Bitmap photo = store.loadPreview(photoId, NoteExchange.MAX_PHOTO_EDGE / 2);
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
                photos.add(encoded);
            } finally {
                photo.recycle();
            }
        }
        return NoteExchange.write(new NoteExchange.Payload(note.title, note.body,
                note.pin == null ? note.receivedPlace : note.pin.label, photos));
    }

}