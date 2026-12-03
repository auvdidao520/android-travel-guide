package com.example.travelguide.notes;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class NoteExchangePreviewChecks {
    private NoteExchangePreviewChecks() {}

    public static void roundTrip(Context app, String sourceId) throws Exception {
        byte[] exported;
        try (NotesStore source = new NotesStore(app)) {
            exported = source.exportNote(sourceId);
        }
        require(exported.length > 100, "note export contains a photo");
        try (NotesStore receiver = new NotesStore(app)) {
            NoteExchange.Payload decoded = NoteExchange.read(new ByteArrayInputStream(exported));
            int previous = receiver.list().size();
            receiver.importNote(decoded);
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
                receiver.importNote(NoteExchange.read(new ByteArrayInputStream(
                    "{\"title\":".getBytes(StandardCharsets.UTF_8))));
                throw new AssertionError("malformed transfer accepted");
            } catch (IOException expected) {
                require(receiver.list().size() == previous + 1, "malformed transfer changed nothing");
            } finally {
                receiver.delete(imported.id);
            }
        }
    }

    private static void require(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
}
