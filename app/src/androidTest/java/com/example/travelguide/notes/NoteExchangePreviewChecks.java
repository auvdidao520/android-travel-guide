package com.example.travelguide.notes;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.ExifInterface;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

public final class NoteExchangePreviewChecks {
    private NoteExchangePreviewChecks() {}

    public static void roundTrip(Context app, String sourceId) throws Exception {
        orientedImport(app);
        NoteTransfer transfer = new NoteTransfer(app);
        try {
            transfer.prepareExport(NotesStore.newId());
            throw new AssertionError("missing source accepted for export");
        } catch (IOException expected) {
            // Failure happens while preparing the private snapshot, before a destination is requested.
        }
        String cancelled = transfer.prepareExport(sourceId);
        transfer.discard(cancelled);
        expectDestinationNotOpened(transfer, cancelled);

        String broken = transfer.prepareExport(sourceId);
        try {
            transfer.transferPrepared(broken, () -> new OutputStream() {
                @Override public void write(int value) throws IOException {
                    throw new IOException("simulated provider write failure");
                }
            });
            throw new AssertionError("provider failure did not propagate");
        } catch (IOException expected) {
            require("simulated provider write failure".equals(expected.getMessage()),
                    "provider error preserved");
        }
        expectDestinationNotOpened(transfer, broken);

        String staged = transfer.prepareExport(sourceId);
        try (NotesStore source = new NotesStore(app)) {
            NotesStore.Note original = source.find(sourceId);
            require(original != null && original.photoIds.size() == 1,
                    "failed export does not change source note");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        // Recreate the transfer object as the activity would after configuration change.
        new NoteTransfer(app).transferPrepared(staged, () -> output);
        byte[] exported = output.toByteArray();
        require(exported.length > 100, "note export contains a photo");
        expectDestinationNotOpened(transfer, staged);
        int previous;
        try (NotesStore receiver = new NotesStore(app)) {
            previous = receiver.list().size();
        }
        transfer.importFrom(new ByteArrayInputStream(exported));
        try (NotesStore receiver = new NotesStore(app)) {
            NotesStore.Note imported = null;
            for (NotesStore.Note note : receiver.list()) {
                if (note.imported && "西湖测试".equals(note.title)) { imported = note; break; }
            }
            require(imported != null && receiver.list().size() == previous + 1, "one separate imported copy");
            require(!sourceId.equals(imported.id) && imported.pin == null
                && "西湖测试".equals(imported.receivedPlace), "only the place label crossed between copies");
            // The summary list intentionally does not fetch photo associations.
            NotesStore.Note detail = receiver.find(imported.id);
            require(detail != null && "一次离线图文验收".equals(detail.body)
                && detail.photoIds.size() == 1, "text and photo persisted");
            Bitmap image = receiver.loadPreview(detail.photoIds.get(0), 120);
            require(image != null && image.getWidth() == 16, "imported private image decodes on Android");
            image.recycle();
            try {
                transfer.importFrom(new ByteArrayInputStream(
                    "{\"title\":".getBytes(StandardCharsets.UTF_8)));
                throw new AssertionError("malformed transfer accepted");
            } catch (IOException expected) {
                require(receiver.list().size() == previous + 1, "malformed transfer changed nothing");
            } finally {
                receiver.delete(imported.id);
            }
        }
    }

    /**
     * Issue #404: a received note photo whose pixels are 480x320 with
     * EXIF Orientation=6 must be stored as the 320x480 image it
     * displays as, not re-encoded sideways without the tag.
     */
    private static void orientedImport(Context app) throws Exception {
        Bitmap sideways = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888);
        sideways.eraseColor(0xff336699);
        File jpeg = new File(app.getCacheDir(), "orientation-check.jpg");
        try (FileOutputStream out = new FileOutputStream(jpeg)) {
            require(sideways.compress(Bitmap.CompressFormat.JPEG, 90, out),
                    "orientation fixture encodes");
        } finally {
            sideways.recycle();
        }
        ExifInterface exif = new ExifInterface(jpeg.getPath());
        exif.setAttribute(ExifInterface.TAG_ORIENTATION,
                String.valueOf(ExifInterface.ORIENTATION_ROTATE_90));
        exif.saveAttributes();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(jpeg)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) bytes.write(buffer, 0, count);
        } finally {
            jpeg.delete();
        }
        byte[] payload = NoteExchange.write(new NoteExchange.Payload(
                "方向检查", "竖拍照片", "杭州",
                Collections.singletonList(bytes.toByteArray())));
        new NoteTransfer(app).importFrom(new ByteArrayInputStream(payload));
        try (NotesStore store = new NotesStore(app)) {
            NotesStore.Note imported = null;
            for (NotesStore.Note note : store.list()) {
                if (note.imported && "方向检查".equals(note.title)) {
                    imported = note;
                    break;
                }
            }
            require(imported != null, "oriented note imported");
            try {
                NotesStore.Note detail = store.find(imported.id);
                require(detail != null && detail.photoIds.size() == 1,
                        "oriented photo persisted");
                Bitmap image = store.loadPreview(detail.photoIds.get(0), 960);
                require(image != null && image.getWidth() == 320
                                && image.getHeight() == 480,
                        "EXIF orientation applied to pixels, got "
                                + (image == null ? "null"
                                    : image.getWidth() + "x" + image.getHeight()));
                image.recycle();
            } finally {
                store.delete(imported.id);
            }
        }
    }

    private static void expectDestinationNotOpened(NoteTransfer transfer, String token) throws Exception {
        try {
            transfer.transferPrepared(token, () -> {
                throw new AssertionError("destination opened without a private snapshot");
            });
            throw new AssertionError("expired/cancelled snapshot was reused");
        } catch (IOException expected) {
            // No destination was touched.
        }
    }

    private static void require(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
}
