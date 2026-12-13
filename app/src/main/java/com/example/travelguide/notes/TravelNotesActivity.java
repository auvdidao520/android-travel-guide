package com.example.travelguide.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.example.travelguide.places.SavedPlaceLinks;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Device-local travel journal. This screen does not create or require a login session. */
public final class TravelNotesActivity extends Activity {
    public static final String EXTRA_OPEN_NEW = "com.example.travelguide.notes.OPEN_NEW";
    public static final String EXTRA_OPEN_NOTE = "com.example.travelguide.notes.OPEN_NOTE";
    public static final String EXTRA_RESULT_ACTION = "com.example.travelguide.notes.RESULT_ACTION";
    public static final String ACTION_VIEW_PIN = "com.example.travelguide.notes.VIEW_PIN";
    public static final String EXTRA_PIN_ID = "com.example.travelguide.notes.PIN_ID";
    public static final String EXTRA_PIN_LABEL = "com.example.travelguide.notes.PIN_LABEL";
    // Only this small selector travels in the launch intent (#812):
    // the notebook reads the saved-place candidates itself instead
    // of the caller carrying every saved place's id and label
    // through the Binder transaction.
    private static final String EXTRA_LOAD_SAVED_PINS = "com.example.travelguide.notes.LOAD_SAVED_PINS";
    private static final int CHOOSE_PHOTOS = 808;
    // The note picker uses its own request-code range so a result from
    // an earlier dismissed chooser cannot consume the next selection.
    private static final int FIRST_NOTE_PICKER = 0x4000;
    private static final int LAST_NOTE_PICKER = 0x7fff;
    private static final int EXPORT_NOTE = 810;
    // Unified with TravelUi: lake-wash page, white cards, teal accent.
    private static final int INK = TravelUi.INK;
    private static final int MUTED = TravelUi.SECONDARY;
    private static final int ACCENT = TravelUi.BLUE;
    private static final int PALE_BLUE = TravelUi.PALE_BLUE;
    private static final int DESTRUCTIVE = 0xffb3262e;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private final ArrayList<NotesStore.Pin> knownPins = new ArrayList<>();
    // The saved-places read failed (#333): distinct from a
    // successful read with zero candidates, which hides the entry.
    private boolean pinsLoadFailed;
    // Candidate read in flight / settled successfully (#812): only
    // these flags ride saved state, never the candidate list.
    private boolean pinsLoading;
    private boolean pinsLoaded;
    private LinearLayout frame;
    private LinearLayout toolbar;
    private LinearLayout content;
    private ScrollView scroll;
    private EditText titleField;
    private EditText bodyField;
    // Editor selection/focus/scroll captured at save time (#822),
    // re-applied once to the rebuilt editor after recreation and
    // then consumed, so later in-place redraws never jump back.
    private boolean pendingEditorRestore;
    private int restoredTitleSelectionStart, restoredTitleSelectionEnd;
    private int restoredBodySelectionStart, restoredBodySelectionEnd;
    private String restoredFocusedField;
    private int restoredEditorScrollY;
    private TextView primaryAction;
    private View newNoteFab;
    private Draft draft;
    private PendingPhotoImport pendingPhotos;
    private PendingNoteDelete pendingDelete;
    private PendingNoteSave pendingSave;
    private PendingNoteOpen pendingOpen;
    // Waiting for Android's chooser, not reading or importing a file yet.
    private int importPickerRequest;
    private int nextImportPickerRequest = FIRST_NOTE_PICKER;
    private String pendingExport;
    private PendingExport preparingExport;
    // A prepared export (or its failure notice) that finished
    // while this page was backgrounded (#698): held by the gate
    // and handed to the system picker exactly once on resume,
    // instead of launching from the background. While held,
    // preparingExport and busy stay set.
    private final NoteExportGate exportGate = new NoteExportGate();
    private String heldExportToken;
    private int heldExportGeneration;
    private boolean heldExportFailed;
    private boolean busy;
    // At most one full-photo preview loading or showing (#344).
    private final PhotoPreviewGate photoPreview = new PhotoPreviewGate();
    private boolean listRendered;
    private int generation;
    // List rows as last rendered, and the opened note's place in
    // the list (#489): closing the editor scrolls back to that note
    // (or its nearest surviving neighbour) instead of the top. The
    // anchor rides in saved state so rotation in the editor keeps it.
    private final ArrayList<View> noteRowViews = new ArrayList<>();
    private final ArrayList<String> noteRowIds = new ArrayList<>();
    private NoteListAnchor listAnchor = NoteListAnchor.none();
    // A note-file import still running (or finished but not yet shown)
    // across recreation (#400): retained in-process so the recreated
    // page receives the one run's outcome instead of silence. The
    // import is never re-run, so a saved note cannot duplicate.
    private static PendingNoteImport retainedNoteImport;
    private PendingNoteImport attachedNoteImport;
    private final Runnable noteImportWakeup =
        () -> runOnUiThread(this::deliverNoteImportOutcome);
    // A note export write still running (or finished but not yet
    // shown) across recreation (#453): retained in-process so the
    // recreated editor receives the one write's outcome -- above
    // all the incomplete-file warning -- instead of silence. The
    // write is never re-run and the target is never deleted.
    private static PendingExportWrite retainedExportWrite;
    private PendingExportWrite attachedExportWrite;
    private final Runnable exportWriteWakeup =
        () -> runOnUiThread(this::deliverExportWriteOutcome);

    public static Intent newForPin(Context context, String pinId, String pinLabel) {
        NotesStore.Pin pin = new NotesStore.Pin(pinId, pinLabel);
        return new Intent(context, TravelNotesActivity.class)
                .putExtra(EXTRA_OPEN_NEW, true)
                .putExtra(EXTRA_PIN_ID, pin.id)
                .putExtra(EXTRA_PIN_LABEL, pin.label);
    }

    /**
     * Ask the notebook to read the current local saved pins itself
     * (#812). The caller hands over no candidate data, however many
     * places are saved; a read failure still keeps the editor's
     * 关联地点 entry as a retry instead of an empty candidate list
     * (#333), it is just discovered here rather than carried in.
     */
    public static Intent withSavedPinsLoad(Intent intent) {
        return intent.putExtra(EXTRA_LOAD_SAVED_PINS, true);
    }

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (getActionBar() != null) getActionBar().hide();
        setTitle("旅行笔记");
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        restorePinsOutcome(savedState);

        frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        TravelUi.inset(this, frame);
        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(8), dp(4), dp(8), dp(4));
        // Glass toolbar floating over the page gradient.
        View glassBar = TravelUi.glassWrap(this, null, toolbar, 26);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(56));
        barParams.setMargins(dp(14), dp(8), dp(14), dp(4));
        frame.addView(glassBar, barParams);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(110));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        frame.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        FrameLayout overlay = new FrameLayout(this);
        overlay.addView(frame, new FrameLayout.LayoutParams(-1, -1));
        newNoteFab = newNoteFab();
        FrameLayout.LayoutParams fabParams = new FrameLayout.LayoutParams(-2, dp(56),
                Gravity.BOTTOM | Gravity.END);
        fabParams.setMargins(0, 0, dp(20), dp(24));
        overlay.addView(newNoteFab, fabParams);
        setContentView(overlay);
        TravelUi.reveal(glassBar);
        TravelUi.reveal(newNoteFab, TravelUi.STAGGER_STEP_MS);

        if (savedState != null) {
            importPickerRequest = savedState.getInt("importPickerRequest");
            nextImportPickerRequest = savedState.getInt("nextImportPickerRequest", FIRST_NOTE_PICKER);
        }
        pendingExport = savedState == null ? null : savedState.getString("pendingExport");
        if (savedState != null) listAnchor = NoteListAnchor.restore(
            savedState.getString("listAnchorId"),
            savedState.getInt("listAnchorIndex", -1),
            savedState.getInt("listAnchorOffset"));
        final String retainedExport = pendingExport;
        // Photos the restored draft / pending save still reference are
        // not orphans even past 24h (#226): collect their ids before
        // queueing the prune that runs alongside the restore below.
        Bundle draftBundle = savedState == null ? null : savedState.getBundle("editor");
        Bundle saveBundle = savedState == null ? null : savedState.getBundle("pendingSave");
        java.util.Set<String> draftPhotoIds = new java.util.HashSet<>();
        if (draftBundle != null) {
            java.util.ArrayList<String> current = draftBundle.getStringArrayList("photos");
            java.util.ArrayList<String> originals = draftBundle.getStringArrayList("originalPhotos");
            if (current != null) draftPhotoIds.addAll(current);
            if (originals != null) draftPhotoIds.addAll(originals);
        }
        if (saveBundle != null) {
            java.util.ArrayList<String> saving = saveBundle.getStringArrayList("photos");
            if (saving != null) draftPhotoIds.addAll(saving);
        }
        IO.execute(() -> {
            new NoteTransfer(getApplicationContext()).prune(retainedExport);
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                store.pruneAbandonedPhotos(draftPhotoIds);
            } catch (RuntimeException ignored) {
                // Old unreferenced copies are maintenance only; saved notes stay accessible.
            }
        });
        Bundle savedDraft = savedState == null ? null : savedState.getBundle("editor");
        if (savedDraft != null) {
            draft = Draft.restore(savedDraft);
            if (savedState.containsKey("editorScrollY")) {
                pendingEditorRestore = true;
                restoredTitleSelectionStart =
                    savedState.getInt("editorTitleSelectionStart");
                restoredTitleSelectionEnd =
                    savedState.getInt("editorTitleSelectionEnd");
                restoredBodySelectionStart =
                    savedState.getInt("editorBodySelectionStart");
                restoredBodySelectionEnd =
                    savedState.getInt("editorBodySelectionEnd");
                restoredFocusedField =
                    savedState.getString("editorFocusedField");
                restoredEditorScrollY = savedState.getInt("editorScrollY");
            }
            drawEditor();
        } else if (savedState == null && getIntent().getBooleanExtra(EXTRA_OPEN_NEW, false)) {
            startDraft(pinOrNull(getIntent().getStringExtra(EXTRA_PIN_ID),
                    getIntent().getStringExtra(EXTRA_PIN_LABEL)));
        } else {
            showList();
            // Direct entry from the 「我的」 preview (#64): open that one
            // note; a deleted id falls back to the list with a notice.
            // After recreation the Intent target alone is not resumed
            // (the editor may already have been closed); only an open
            // that was still pending when state was saved resumes
            // (issue #257).
            String openNote = savedState == null
                ? getIntent().getStringExtra(EXTRA_OPEN_NOTE)
                : savedState.getString("pendingOpen");
            PendingNoteOpen resumed = PendingNoteOpen.restore(openNote, draft != null);
            if (resumed != null) openNote(resumed.noteId);
        }
        // A deletion confirmed just before recreation (e.g. rotation
        // while the background delete runs) is finished by this
        // instance: the editor stays busy and returns to the list, so
        // the deleted note cannot be edited or saved back (issue #160).
        pendingDelete = savedState == null ? null
                : PendingNoteDelete.restore(savedState.getString("pendingDelete"));
        if (pendingDelete != null) runDelete();
        // A save submitted just before recreation (e.g. rotation while
        // the background write runs) is finished by this instance: the
        // editor stays busy and returns to the list on success, so
        // already-submitted content is never offered as unsaved changes
        // to discard. A confirmed deletion wins if both somehow appear.
        Bundle savedSave = savedState == null ? null : savedState.getBundle("pendingSave");
        if (savedSave != null && pendingDelete == null) {
            PendingNoteSave restored = PendingNoteSave.restore(
                    savedSave.getString("noteId"), savedSave.getBoolean("existing"),
                    savedSave.getString("title"), savedSave.getString("body"),
                    savedSave.getString("pinId"), savedSave.getString("pinLabel"),
                    savedSave.getStringArrayList("photos"));
            if (restored != null && draft != null && !draft.imported
                    && restored.belongsTo(draft.id)) {
                pendingSave = restored;
                runSave();
            }
        }
        // Photos picked just before recreation (e.g. rotation during the
        // background copy) are re-imported into the restored draft; the
        // destroyed instance only cleans up its own copies. If the saved
        // selection no longer belongs to the open draft, say so instead
        // of dropping it silently.
        Bundle savedImport = savedState == null ? null : savedState.getBundle("pendingPhotos");
        if (savedImport != null) {
            PendingPhotoImport restored = PendingPhotoImport.restore(
                    savedImport.getString("draftId"),
                    savedImport.getStringArrayList("uris"),
                    savedImport.getBoolean("overflow"), NotesStore.MAX_PHOTOS,
                    savedImport.getInt("slots"));
            if (restored != null && pendingDelete == null && pendingSave == null && draft != null && !draft.imported
                    && restored.belongsTo(draft.id)) {
                pendingPhotos = restored;
                startPhotoImport(restored);
            } else if (restored != null && pendingDelete == null && pendingSave == null) {
                toast("未能恢复刚选的照片，请重新选择。");
            }
        }
        // An export still being prepared when recreation hit (picker not
        // yet shown) is re-prepared by this instance so the picker still
        // opens; the destroyed instance only discards its own token. If
        // it no longer belongs to the open draft, say so instead of
        // dropping it silently (#218).
        preparingExport = savedState == null ? null
                : PendingExport.restore(savedState.getString("preparingExport"));
        if (preparingExport != null && (pendingDelete != null || pendingSave != null)) {
            // A submitted delete/save supersedes the interrupted export.
            preparingExport = null;
        } else if (preparingExport != null) {
            syncFields();
            if (draft != null && draft.existing && preparingExport.belongsTo(draft.id)
                    && !draft.dirty()) {
                prepareExport(preparingExport.noteId);
            } else {
                preparingExport = null;
                toast("导出已中断，请重新点导出游记。");
            }
        }
        // A preparation failure held while backgrounded, then the
        // process died (#698): the notice is still owed on resume.
        if (savedState != null && savedState.getBoolean("heldExportFailed")) {
            heldExportFailed = true;
            exportGate.prepared();
            setBusy(true);
        }
        // A note-file import was running when recreation hit (#400):
        // receive that one run's outcome here -- success refreshes the
        // list, failure is shown -- instead of dropping both. Never
        // re-import: the first run may already have saved the note.
        // If the process died first, nothing is retained and the
        // outcome is honestly unconfirmed.
        if (savedState != null && savedState.getBoolean("pendingNoteImport")
                && draft == null && pendingDelete == null) {
            if (retainedNoteImport != null && !retainedNoteImport.isConsumed()) {
                attachedNoteImport = retainedNoteImport;
                setBusy(true);
                attachedNoteImport.attach(noteImportWakeup);
            } else {
                retainedNoteImport = null;
                toast("导入结果未能确认，请先查看列表，避免重复导入。");
            }
        }
        // An export write was running when recreation hit (#453):
        // receive that one write's outcome here instead of dropping
        // it. Never re-write or delete the target; if the process
        // died first, the outcome is honestly unconfirmed and the
        // chosen file may be incomplete.
        if (savedState != null && savedState.getBoolean("pendingExportWrite")) {
            if (retainedExportWrite != null && !retainedExportWrite.isConsumed()) {
                attachedExportWrite = retainedExportWrite;
                setBusy(true);
                attachedExportWrite.attach(exportWriteWakeup);
            } else {
                retainedExportWrite = null;
                toast("导出结果未能确认，所选文件可能为空或不完整，请核对后再决定是否重新导出。");
            }
        }
        // Reopen the full-photo preview rotation interrupted (#704),
        // whether it was already showing or still loading. Only the
        // same photo, only while it still belongs to the restored
        // draft, and never over a submitted save/delete; the gate
        // keeps it to one dialog.
        String previewPhoto = savedState == null ? null
                : savedState.getString("previewPhoto");
        if (previewPhoto != null && draft != null
                && draft.photos.contains(previewPhoto)
                && pendingDelete == null && pendingSave == null)
            openPhoto(previewPhoto);
    }

    @Override protected void onDestroy() {
        // Stop receiving the import outcome; it stays retained for the
        // recreated instance (#400).
        if (attachedNoteImport != null) attachedNoteImport.detach(noteImportWakeup);
        // Same for the export write outcome (#453).
        if (attachedExportWrite != null) attachedExportWrite.detach(exportWriteWakeup);
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        exportGate.resumed();
        // Back on the note page: a picker (or failure notice) held
        // while backgrounded may show now, exactly once (#698).
        if (exportGate.consumeHeldOnResume()) {
            if (heldExportToken != null) {
                String token = heldExportToken;
                int request = heldExportGeneration;
                heldExportToken = null;
                preparingExport = null;
                setBusy(false);
                if (alive() && generation == request) {
                    openExportPicker(token);
                } else {
                    discardExport(token);
                    toast("导出已中断，请重新点导出游记。");
                }
            } else if (heldExportFailed) {
                heldExportFailed = false;
                setBusy(false);
                toast("无法准备游记，未创建导出文件。");
            }
        }
    }

    @Override protected void onPause() {
        exportGate.paused();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        syncFields();
        if (draft != null) out.putBundle("editor", draft.snapshot());
        // The draft text alone rebuilt the editor at the top with
        // no selection or focus (#822): carry where the user was
        // editing and reading, for the same draft only.
        if (draft != null && titleField != null && bodyField != null) {
            out.putInt("editorTitleSelectionStart",
                titleField.getSelectionStart());
            out.putInt("editorTitleSelectionEnd",
                titleField.getSelectionEnd());
            out.putInt("editorBodySelectionStart",
                bodyField.getSelectionStart());
            out.putInt("editorBodySelectionEnd",
                bodyField.getSelectionEnd());
            out.putString("editorFocusedField",
                bodyField.hasFocus() ? "body"
                    : titleField.hasFocus() ? "title" : null);
            out.putInt("editorScrollY", scroll.getScrollY());
        }
        // A full-photo preview loading or showing survives rotation
        // (#704): persist only its photo id; the recreated page
        // reopens it if the photo is still in the restored draft.
        // A preview the user already closed released the gate, so
        // nothing is saved and nothing reopens.
        if (draft != null && photoPreview.current() != null
                && draft.photos.contains(photoPreview.current()))
            out.putString("previewPhoto", photoPreview.current());
        if (pendingPhotos != null) {
            Bundle pending = new Bundle();
            pending.putString("draftId", pendingPhotos.draftId);
            pending.putStringArrayList("uris", new ArrayList<>(pendingPhotos.uris));
            pending.putBoolean("overflow", pendingPhotos.overflow);
            pending.putInt("slots", pendingPhotos.slots);
            out.putBundle("pendingPhotos", pending);
        }
        if (pendingDelete != null) out.putString("pendingDelete", pendingDelete.noteId);
        if (pendingSave != null) {
            Bundle pending = new Bundle();
            pending.putString("noteId", pendingSave.noteId);
            pending.putBoolean("existing", pendingSave.existing);
            pending.putString("title", pendingSave.title);
            pending.putString("body", pendingSave.body);
            pending.putString("pinId", pendingSave.pinId);
            pending.putString("pinLabel", pendingSave.pinLabel);
            pending.putStringArrayList("photos", new ArrayList<>(pendingSave.photos));
            out.putBundle("pendingSave", pending);
        }
        if (pendingOpen != null && draft == null)
            out.putString("pendingOpen", pendingOpen.noteId);
        out.putInt("importPickerRequest", importPickerRequest);
        out.putInt("nextImportPickerRequest", nextImportPickerRequest);
        out.putString("pendingExport", pendingExport);
        if (preparingExport != null) out.putString("preparingExport", preparingExport.noteId);
        if (heldExportFailed) out.putBoolean("heldExportFailed", true);
        if (attachedNoteImport != null && !attachedNoteImport.isConsumed())
            out.putBoolean("pendingNoteImport", true);
        // Only the settled pins outcome rides along (#442/#812):
        // recreation re-reads the candidates itself after a success
        // and keeps an honest failure, without re-carrying the
        // whole candidate list through saved state.
        out.putBoolean("pinsLoadFailed", pinsLoadFailed);
        out.putBoolean("pinsLoaded", pinsLoaded);
        if (attachedExportWrite != null && !attachedExportWrite.isConsumed())
            out.putBoolean("pendingExportWrite", true);
        // Browsing without opening a note captured no anchor, so
        // rotation returned to the list top (#657): capture the
        // visible row now, before persisting the anchor.
        captureVisibleListAnchor();
        out.putString("listAnchorId", listAnchor.noteId);
        out.putInt("listAnchorIndex", listAnchor.index);
        out.putInt("listAnchorOffset", listAnchor.offset);
        super.onSaveInstanceState(out);
    }

    @Override public void onBackPressed() {
        if (draft == null && importGateHeld()) {
            // Same rule as the toolbar back (#618): leaving now
            // would strand the retained import's outcome on a page
            // nobody reopens, and a fresh list could resubmit the
            // same file unaware. Wait for the one run to land.
            toast("正在导入游记，请等待导入完成。");
            return;
        }
        if (busy) return;
        if (draft == null) super.onBackPressed();
        else closeEditor();
    }

    /** The list's one guarded exit, shared by toolbar and system back (#618). */
    private void leaveList() {
        if (importGateHeld()) {
            toast("正在导入游记，请等待导入完成。");
            return;
        }
        if (busy) return;
        finish();
    }

    /**
     * Decide the candidate read for this instance (#812). A settled
     * failure from the previous instance stands (#442) until the
     * user retries; a settled success re-reads the same saved set
     * here; a fresh open with the load selector reads it now. No
     * candidate list ever arrives through intent or saved state.
     */
    private void restorePinsOutcome(Bundle savedState) {
        if (!getIntent().getBooleanExtra(EXTRA_LOAD_SAVED_PINS, false)) return;
        if (savedState != null && savedState.containsKey("pinsLoadFailed")) {
            pinsLoadFailed = savedState.getBoolean("pinsLoadFailed");
            pinsLoaded = savedState.getBoolean("pinsLoaded");
            if (pinsLoadFailed) return;
        }
        loadSavedPins();
    }

    /** Read the saved-place candidates off-thread (#812). */
    private void loadSavedPins() {
        if (pinsLoading) return;
        pinsLoading = true;
        IO.execute(() -> {
            List<NotesStore.Pin> pins = null;
            try { pins = SavedPlaceLinks.forNotebook(this); }
            catch (Exception failed) { /* named by the entry below */ }
            List<NotesStore.Pin> loaded = pins;
            runOnUiThread(() -> {
                pinsLoading = false;
                if (!alive()) return;
                if (loaded == null) {
                    // Failure is not an empty candidate list (#333):
                    // the entry stays as a retry, existing candidates
                    // (from an earlier success) are kept.
                    pinsLoadFailed = true;
                } else {
                    // Linear order-preserving dedup by id (#790).
                    HashSet<String> seen = new HashSet<>();
                    knownPins.clear();
                    for (NotesStore.Pin pin : loaded)
                        if (pin != null && seen.add(pin.id)) knownPins.add(pin);
                    pinsLoadFailed = false;
                    pinsLoaded = true;
                }
                if (draft != null && pendingSave == null) {
                    syncFields();
                    drawEditor();
                }
            });
        });
    }

    /** An import still running (or undelivered) bars another import (#478). */
    private boolean importGateHeld() {
        return attachedNoteImport != null && attachedNoteImport.blocksNewImport();
    }

    private void showList() {
        draft = null;
        // Refreshing/retrying the list must not release an import
        // still in flight: busy stays held by the pending import
        // until its own outcome is delivered (#478).
        busy = importGateHeld();
        listRendered = false;
        noteRowViews.clear();
        noteRowIds.clear();
        titleField = null;
        bodyField = null;
        final int request = ++generation;
        newNoteFab.setVisibility(View.VISIBLE);
        header("返回", v -> leaveList(), "导入游记", v -> chooseImport());
        setBusy(busy); // rebuilt header inherits the import gate
        showListTitle();
        add(GlassDetails.skeletonCard(this, "正在读取笔记"), -2, 0);
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                List<NotesStore.Note> notes = store.list();
                runOnUiThread(() -> {
                    if (!alive() || generation != request || draft != null) return;
                    listRendered = true;
                    showListTitle();
                    if (notes.isEmpty()) {
                        listAnchor = NoteListAnchor.none();
                        addEmptyRow();
                    }
                    for (NotesStore.Note item : notes) addNoteRow(item);
                    restoreListAnchor();
                    TravelUi.enterStagger(content);
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (!alive() || generation != request || draft != null) return;
                    listRendered = true;
                    showListTitle();
                    add(actionRow("重试", ACCENT, v -> showList()), dp(52), 0);
                    toast("暂时无法读取笔记。");
                });
            }
        });
    }

    /**
     * Scroll the rebuilt list back to the opened note (#489). The
     * detail opened from the top; the list returns to where the
     * user left it. Consumed once, so later list reloads (import,
     * retry) do not jump.
     */
    private void restoreListAnchor() {
        if (!listAnchor.isActive()) return;
        final NoteListAnchor pending = listAnchor;
        int target = listAnchor.resolveIndex(noteRowIds);
        int offset = listAnchor.offset;
        if (target < 0 || target >= noteRowViews.size()) {
            listAnchor = NoteListAnchor.none();
            return;
        }
        View row = noteRowViews.get(target);
        // Consume the anchor only once the posted scroll actually
        // applies (#681): clearing it here let a second rotation
        // in the post window recapture the not-yet-scrolled
        // viewport (the list top) over the recovered position.
        // While pending, captureVisibleListAnchor leaves the
        // active anchor alone and onSaveInstanceState hands it to
        // the next incarnation untouched. The identity guard
        // keeps a newer anchor captured after queueing.
        scroll.post(() -> {
            if (listAnchor == pending)
                listAnchor = NoteListAnchor.none();
            scroll.scrollTo(0, Math.max(0, row.getTop() - offset));
        });
    }

    /** Remember the tapped note's place before the editor resets scroll (#489). */
    private void captureListAnchor(String id) {
        int index = noteRowIds.indexOf(id);
        if (index >= 0 && index < noteRowViews.size()) {
            listAnchor = NoteListAnchor.of(id, index,
                noteRowViews.get(index).getTop() - scroll.getScrollY());
        } else if (!listAnchor.isActive() || !id.equals(listAnchor.noteId)) {
            // Direct entry (list not rendered yet): anchor by id
            // alone; a restored anchor for the same note keeps its
            // captured offset instead of being overwritten.
            listAnchor = NoteListAnchor.of(id, -1, 0);
        }
    }

    /**
     * Anchor the row being browsed at save time (#657), so
     * rotation without opening any note restores this
     * neighbourhood instead of the list top. Only while browsing
     * the rendered list: with the editor open the opened note's
     * anchor stands, an existing anchor (tap in flight, restored
     * but unconsumed) is never overwritten, and an unrendered
     * list has no visible row to capture.
     */
    private void captureVisibleListAnchor() {
        if (draft != null || listAnchor.isActive()
                || noteRowViews.isEmpty()) return;
        int[] bottoms = new int[noteRowViews.size()];
        for (int i = 0; i < bottoms.length; i++)
            bottoms[i] = noteRowViews.get(i).getBottom();
        int index = NoteListAnchor.visibleIndex(bottoms, scroll.getScrollY());
        if (index < 0 || index >= noteRowIds.size()) return;
        listAnchor = NoteListAnchor.of(noteRowIds.get(index), index,
            noteRowViews.get(index).getTop() - scroll.getScrollY());
    }

    private void showListTitle() {
        content.removeAllViews();
        add(TravelUi.heading(this, "旅行笔记", 28), -2, 14);
    }

    /** Glass pill FAB over the card stream; label stays readable text. */
    private View newNoteFab() {
        TextView fab = label("新建", 16, ACCENT, true);
        fab.setGravity(Gravity.CENTER);
        fab.setPadding(dp(24), 0, dp(24), 0);
        fab.setContentDescription("新建");
        fab.setFocusable(true);
        fab.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        fab.setOnClickListener(v -> startDraft(null));
        return TravelUi.glassWrap(this, null, fab, 28);
    }

    private void addEmptyRow() {
        // Glass empty state; original message kept, with a way to start writing.
        add(GlassDetails.emptyCard(this, "荷花", "还没有笔记", "新建笔记",
            v -> startDraft(null)), -2, 0);
    }

    private void addNoteRow(NotesStore.Note note) {
        LinearLayout card = TravelUi.card(this);
        card.setPadding(0, 0, 0, dp(16));
        card.setClipToOutline(true);
        card.setForeground(tappable(Color.TRANSPARENT, 24));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openNote(note.id));

        // 自绘矢量封面（无外部版权素材），按标题选景；玻璃场景签压图采样封面。
        card.addView(GlassDetails.coverWithGlassChip(this,
            NoteRules.blank(note.title) ? "未命名笔记" : note.title, "", 86, 24, true));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(18), dp(14), dp(18), 0);
        card.addView(words);

        TextView title = label(NoteRules.blank(note.title) ? "未命名笔记" : note.title, 17, INK, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(title);
        if (!note.body.isEmpty()) {
            TextView excerpt = label(note.body, 15, MUTED, false);
            excerpt.setMaxLines(2);
            excerpt.setEllipsize(TextUtils.TruncateAt.END);
            excerpt.setPadding(0, dp(5), 0, 0);
            words.addView(excerpt);
        }
        String when = chineseDate(note.updatedAt);
        TextView details = label(note.imported ? "收到的游记 · " + when : when,
                13, note.imported ? ACCENT : MUTED, false);
        details.setPadding(0, dp(9), 0, 0);
        words.addView(details);
        if (note.receivedPlace != null) {
            TextView place = label(note.receivedPlace, 13, MUTED, false);
            place.setPadding(0, dp(3), 0, 0);
            words.addView(place);
        }
        if (note.pin != null) {
            if (canReturnPin()) {
                TextView pin = action(note.pin.label + "  ›", ACCENT, v -> returnPin(note.pin));
                pin.setPadding(0, 0, 0, 0);
                pin.setContentDescription("在地图上查看 " + note.pin.label);
                words.addView(pin, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            } else {
                TextView pin = label(note.pin.label, 14, ACCENT, false);
                pin.setPadding(0, dp(5), 0, 0);
                words.addView(pin);
            }
        }
        noteRowViews.add(card);
        noteRowIds.add(note.id);
        add(card, -2, 12);
    }

    private String chineseDate(long millis) {
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(millis);
        String pattern = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                ? "M月d日" : "yyyy年M月d日";
        return new SimpleDateFormat(pattern, Locale.CHINA).format(new Date(millis));
    }

    private void openNote(String id) {
        if (busy) return;
        if (draft == null) captureListAnchor(id);
        pendingOpen = PendingNoteOpen.begin(id);
        setBusy(true);
        final int request = ++generation;
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                NotesStore.Note note = store.find(id);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
                    pendingOpen = null;
                    setBusy(false);
                    if (note == null) {
                        showList();
                        toast("这条笔记已不存在。");
                    } else {
                        draft = new Draft(note.id, true, note.title, note.body, note.pin, note.photoIds);
                        draft.imported = note.imported;
                        draft.receivedPlace = note.receivedPlace;
                        drawEditor();
                        scroll.post(() -> scroll.scrollTo(0, 0));
                    }
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
                    pendingOpen = null;
                    setBusy(false);
                    // Direct entry rejected the list read, so only the
                    // skeleton is showing; reload the list instead of
                    // stranding it (issue #256). A rendered list or an
                    // open editor is kept and only the toast shows.
                    if (NoteRules.reloadListAfterOpenFailure(listRendered, draft != null))
                        showList();
                    else
                        // The rendered list never lost its position;
                        // no anchor jump is owed on a later reload.
                        listAnchor = NoteListAnchor.none();
                    toast("暂时无法打开这条笔记。");
                });
            }
        });
    }

    private void startDraft(NotesStore.Pin pin) {
        if (busy) return;
        // A new note lands at the top after saving; no list anchor.
        listAnchor = NoteListAnchor.none();
        draft = new Draft(NotesStore.newId(), false, "", "", pin, new ArrayList<>());
        scroll.scrollTo(0, 0);
        drawEditor();
    }

    private void drawEditor() {
        final Draft current = draft;
        ++generation;
        if (current.imported) {
            drawReceived(current);
            return;
        }
        newNoteFab.setVisibility(View.GONE);
        header("取消", v -> closeEditor(), "保存", v -> save());
        content.removeAllViews();
        add(TravelUi.heading(this, current.existing ? "编辑笔记" : "新建笔记", 28), -2, 14);
        LinearLayout editor = TravelUi.card(this);
        editor.setPadding(dp(18), dp(9), dp(18), dp(14));
        titleField = field("标题", current.title, false);
        titleField.setTextSize(22);
        titleField.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        editor.addView(titleField, new LinearLayout.LayoutParams(-1, dp(52)));

        View rule = new View(this);
        rule.setBackgroundColor(TravelUi.LINE);
        editor.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));

        bodyField = field("记录此刻…", current.body, true);
        bodyField.setMinLines(6);
        bodyField.setGravity(Gravity.TOP | Gravity.START);
        bodyField.setPadding(0, dp(13), 0, dp(6));
        editor.addView(bodyField, new LinearLayout.LayoutParams(-1, -2));
        add(editor, -2, 14);

        if (!knownPins.isEmpty() || current.pin != null || pinsLoadFailed
                || pinsLoading) {
            // A failed candidate read keeps the entry as a retry
            // (#333), including when a place is already linked: the
            // entry names the failure and the chooser offers an
            // in-place re-read, so retrying never requires unlinking
            // first (#451). Cancelling keeps the existing link.
            boolean directRetry = pinsLoadFailed && knownPins.isEmpty() && current.pin == null;
            String title = pinsLoading && knownPins.isEmpty()
                    ? "关联地点（正在读取收藏…）"
                : directRetry ? "关联地点（收藏读取失败，点按重试）"
                : current.pin == null ? "关联地点"
                : pinsLoadFailed && knownPins.isEmpty()
                    ? "地点： " + current.pin.label + "（收藏读取失败）"
                    : "地点： " + current.pin.label;
            TextView chip = action(title, ACCENT, v -> {
                if (pinsLoading && knownPins.isEmpty())
                    toast("正在读取收藏，请稍候。");
                else if (directRetry) retryPins();
                else choosePin();
            });
            chip.setBackground(tappable(PALE_BLUE, 16));
            chip.setMaxLines(2);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            add(chip, -2, 8);
            if (current.pin != null && canReturnPin()) {
                add(actionRow("在地图上查看", ACCENT, v -> returnPin(current.pin)), dp(52), 10);
            }
        }
        drawPhotos(current);
        if (current.existing) {
            add(actionRow("导出游记", ACCENT, v -> chooseExport()), dp(52), 8);
            add(actionRow("删除笔记", DESTRUCTIVE, v -> confirmDelete()), dp(52), 0);
        }
        // Do not launch the keyboard until the user chooses a field.
        content.setFocusableInTouchMode(true);
        if (pendingEditorRestore) {
            // Recreation of the same draft (#822): put the selection
            // (clamped to the restored text), the editing focus and
            // the reading position back where the user left them,
            // once -- later redraws of this instance must not jump.
            pendingEditorRestore = false;
            int[] titleSelection = EditorSelection.clamp(
                restoredTitleSelectionStart, restoredTitleSelectionEnd,
                titleField.getText().length());
            titleField.setSelection(titleSelection[0], titleSelection[1]);
            int[] bodySelection = EditorSelection.clamp(
                restoredBodySelectionStart, restoredBodySelectionEnd,
                bodyField.getText().length());
            bodyField.setSelection(bodySelection[0], bodySelection[1]);
            if ("body".equals(restoredFocusedField)) bodyField.requestFocus();
            else if ("title".equals(restoredFocusedField)) titleField.requestFocus();
            else content.requestFocus();
            final int scrollY = Math.max(0, restoredEditorScrollY);
            scroll.post(() -> scroll.scrollTo(0, scrollY));
        } else if (!titleField.hasFocus() && !bodyField.hasFocus()) {
            content.requestFocus();
        }
    }

    private void drawReceived(Draft current) {
        // A received note has no editor to restore selection into;
        // drop any pending restore so it cannot land on a later draft.
        pendingEditorRestore = false;
        titleField = null;
        bodyField = null;
        newNoteFab.setVisibility(View.GONE);
        header("返回", v -> closeEditor(), "导出", v -> chooseExport());
        content.removeAllViews();
        TextView eyebrow = label("收到的游记", 13, ACCENT, true);
        eyebrow.setLetterSpacing(.08f);
        add(eyebrow, -2, 7);
        add(TravelUi.heading(this, NoteRules.blank(current.title) ? "未命名游记" : current.title, 28), -2, 10);
        if (current.receivedPlace != null) {
            add(label(current.receivedPlace, 15, MUTED, false), -2, 12);
        }
        if (!current.body.isEmpty()) {
            LinearLayout paperCard = TravelUi.card(this);
            TextView text = label(current.body, 16, INK, false);
            text.setTextIsSelectable(true);
            text.setLineSpacing(0, 1.35f);
            paperCard.addView(text);
            add(paperCard, -2, 16);
        }
        drawPhotos(current);
        add(actionRow("删除收到的游记", DESTRUCTIVE, v -> confirmDelete()), dp(52), 0);
    }

    private EditText field(String hint, String value, boolean multiline) {
        EditText field = new EditText(this);
        field.setBackgroundColor(Color.TRANSPARENT);
        field.setPadding(0, 0, 0, 0);
        field.setTextSize(17);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setSingleLine(!multiline);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(
                multiline ? NotesStore.MAX_BODY : NotesStore.MAX_TITLE)});
        field.setText(value);
        return field;
    }

    private boolean canReturnPin() { return getCallingActivity() != null; }

    private void returnPin(NotesStore.Pin pin) {
        if (busy || pin == null || !canReturnPin()) return;
        syncFields();
        if (draft != null && draft.dirty()) {
            new AlertDialog.Builder(this).setTitle("放弃未保存的修改？")
                    .setNegativeButton("继续编辑", null)
                    .setPositiveButton("查看地图", (d, which) -> {
                        ArrayList<String> pending = new ArrayList<>(draft.photos);
                        pending.removeAll(draft.originalPhotos);
                        discardUnattached(pending);
                        finishWithPin(pin);
                    }).show();
        } else {
            finishWithPin(pin);
        }
    }

    private void finishWithPin(NotesStore.Pin pin) {
        setResult(RESULT_OK, new Intent()
                .putExtra(EXTRA_RESULT_ACTION, ACTION_VIEW_PIN)
                .putExtra(EXTRA_PIN_ID, pin.id)
                .putExtra(EXTRA_PIN_LABEL, pin.label));
        finish();
    }

    /** Re-read the saved places in place after a failed open (#333). */
    private void retryPins() {
        if (busy || draft == null || pinsLoading) return;
        pinsLoading = true;
        // Bind the re-read to this draft (#439): a late result must not
        // redraw a different editor the user opened meanwhile.
        final Draft current = draft;
        syncFields();
        IO.execute(() -> {
            List<NotesStore.Pin> pins = null;
            try { pins = SavedPlaceLinks.forNotebook(this); }
            catch (Exception failed) { /* entry stays, named below */ }
            List<NotesStore.Pin> loaded = pins;
            runOnUiThread(() -> {
                pinsLoading = false;
                if (!alive() || draft != current) return;
                if (loaded == null) {
                    toast("收藏读取失败，请稍后重试。");
                    return;
                }
                HashSet<String> seen = new HashSet<>();
                knownPins.clear();
                for (NotesStore.Pin pin : loaded)
                    if (pin != null && seen.add(pin.id)) knownPins.add(pin);
                pinsLoadFailed = false;
                pinsLoaded = true;
                // A save submitted while the re-read ran owns the editor
                // until it settles (#439): keep the candidates, but do
                // not redraw over it — the redraw bumped the generation
                // and stranded the landed write in a busy editor. The
                // save outcome redraws or leaves as it normally does.
                if (pendingSave != null) return;
                syncFields();
                drawEditor();
                if (knownPins.isEmpty()) toast("收藏里还没有带坐标的地点。");
            });
        });
    }

    private void choosePin() {
        if (busy || draft == null) return;
        ArrayList<NotesStore.Pin> choices = new ArrayList<>(knownPins);
        HashSet<String> choiceIds = new HashSet<>();
        for (NotesStore.Pin pin : choices) choiceIds.add(pin.id);
        if (draft.pin != null && !choiceIds.contains(draft.pin.id)) {
            choices.add(draft.pin);
        }
        // Duplicate-label counts once, not per row (#790): the
        // chooser must stay linear in the candidate count.
        HashMap<String, Integer> labelCounts = new HashMap<>();
        for (NotesStore.Pin pin : choices)
            labelCounts.merge(pin.label, 1, Integer::sum);
        // After a failed candidate read, the chooser itself offers
        // re-reading the saved places (#451): the current link stays
        // untouched unless the user picks another row, so a failed
        // retry or a cancel keeps the existing place.
        boolean offerRetry = pinsLoadFailed && knownPins.isEmpty();
        int offset = offerRetry ? 2 : 1;
        String[] labels = new String[choices.size() + offset];
        labels[0] = "不关联地点";
        if (offerRetry) labels[1] = "重新读取收藏";
        for (int i = 0; i < choices.size(); i++) {
            labels[i + offset] = choices.get(i).label;
            // A previously linked place no longer in the saved list can
            // share its plain label with a saved candidate; mark it so
            // the two rows are not identical (#264).
            if (draft.pin != null && choices.get(i).id.equals(draft.pin.id)
                    && labelCounts.getOrDefault(draft.pin.label, 0) > 1) {
                labels[i + offset] += "（当前关联）";
            }
        }
        new AlertDialog.Builder(this).setTitle("关联地点").setItems(labels, (dialog, which) -> {
            if (offerRetry && which == 1) {
                // Re-read in place; draft.pin is not cleared first,
                // so failure keeps the existing link (#451).
                retryPins();
                return;
            }
            syncFields();
            draft.pin = which == 0 ? null : choices.get(which - offset);
            drawEditor();
        }).setNegativeButton("取消", null).show();
    }

    private void drawPhotos(Draft current) {
        if (current.imported && current.photos.isEmpty()) return;
        add(label("照片", 17, INK, true), -2, 8);
        if (!current.imported && current.photos.size() < NotesStore.MAX_PHOTOS) {
            add(actionRow("添加照片", ACCENT, v -> choosePhotos()), dp(52), 10);
        }
        for (int index = 0; index < current.photos.size(); index++) {
            final String photoId = current.photos.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(11), dp(8), dp(8), dp(8));
            row.setBackground(paper(Color.WHITE, 20));
            ImageView picture = new ImageView(this);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setBackground(paper(PALE_BLUE, 14));
            picture.setClipToOutline(true);
            picture.setContentDescription("查看照片 " + (index + 1));
            picture.setOnClickListener(v -> openPhoto(photoId));
            row.addView(picture, new LinearLayout.LayoutParams(dp(72), dp(66)));
            if (!current.imported) {
                View spacer = new View(this);
                row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                TextView remove = action("移除", DESTRUCTIVE, v -> removePhoto(photoId));
                row.addView(remove, new LinearLayout.LayoutParams(-2, dp(48)));
            }
            add(row, -2, 9);
            loadPhoto(picture, photoId);
        }
    }

    private void choosePhotos() {
        if (busy || draft == null || draft.imported || draft.photos.size() >= NotesStore.MAX_PHOTOS) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(picker, CHOOSE_PHOTOS);
        } catch (ActivityNotFoundException e) {
            toast("找不到系统图片选择器。");
        }
    }

    private void chooseImport() {
        if (busy || importGateHeld() || draft != null || importPickerRequest != 0) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain",
                        "application/octet-stream"});
        int request = nextImportPickerRequest;
        nextImportPickerRequest = request == LAST_NOTE_PICKER ? FIRST_NOTE_PICKER : request + 1;
        importPickerRequest = request;
        updatePrimaryAction();
        try {
            startActivityForResult(picker, request);
        } catch (ActivityNotFoundException | SecurityException e) {
            importPickerRequest = 0;
            updatePrimaryAction();
            toast("找不到系统文件选择器。");
        }
    }

    private void chooseExport() {
        if (busy || draft == null || !draft.existing) return;
        syncFields();
        if (draft.dirty()) {
            toast("请先保存修改，再导出游记。");
            return;
        }
        preparingExport = PendingExport.begin(draft.id);
        prepareExport(draft.id);
    }

    /** Prepare the export snapshot, then hand its token to the picker. */
    private void prepareExport(String noteId) {
        int request = generation;
        setBusy(true);
        IO.execute(() -> {
            NoteTransfer transfer = new NoteTransfer(getApplicationContext());
            try {
                String token = transfer.prepareExport(noteId);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) {
                        IO.execute(() -> transfer.discard(token));
                        return;
                    }
                    // Backgrounded while preparing (#698): hold
                    // the picker for the next resume, keeping the
                    // preparing state, instead of launching the
                    // system save UI from the background. No
                    // target file exists until the user picks one.
                    if (exportGate.prepared()
                            != NoteExportGate.Decision.LAUNCH) {
                        heldExportToken = token;
                        heldExportGeneration = request;
                        return;
                    }
                    preparingExport = null;
                    setBusy(false);
                    openExportPicker(token);
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    preparingExport = null;
                    if (alive() && generation == request
                            && exportGate.prepared()
                                != NoteExportGate.Decision.LAUNCH) {
                        // Hold the failure notice for resume too
                        // (#698); busy stays until it is shown.
                        heldExportFailed = true;
                        return;
                    }
                    fail(request, "无法准备游记，未创建导出文件。");
                });
            }
        });
    }

    private void openExportPicker(String token) {
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "旅行游记.json");
        pendingExport = token;
        try {
            startActivityForResult(picker, EXPORT_NOTE);
        } catch (ActivityNotFoundException e) {
            pendingExport = null;
            discardExport(token);
            toast("找不到系统文件选择器。");
        }
    }

    private void discardExport(String token) {
        IO.execute(() -> new NoteTransfer(getApplicationContext()).discard(token));
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        Uri selection = resultCode == RESULT_OK && result != null ? result.getData() : null;
        if (importPickerRequest != 0 && requestCode == importPickerRequest) {
            importPickerRequest = 0;
            updatePrimaryAction();
            if (selection != null) importNote(selection);
            return;
        }
        if (requestCode == EXPORT_NOTE) {
            String token = pendingExport;
            pendingExport = null;
            if (token != null) {
                if (selection != null && "content".equals(selection.getScheme())) exportNote(token, selection);
                else discardExport(token);
            }
            return;
        }
        if (requestCode != CHOOSE_PHOTOS || resultCode != RESULT_OK || result == null
                || draft == null || draft.imported) return;
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        if (result.getData() != null) uris.add(result.getData());
        ClipData clips = result.getClipData();
        // Keep the importer's whole bounded fallback pool, not just
        // the free slots: a candidate that fails to read must not
        // leave a slot empty while a later pick was dropped here
        // before the importer ever saw it (#403).
        int candidateLimit = PendingPhotoImport.candidateLimit(
                draft.photos.size(), NotesStore.MAX_PHOTOS);
        if (clips != null) {
            for (int i = 0; i < clips.getItemCount() && uris.size() < candidateLimit; i++) {
                Uri uri = clips.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        }
        if (uris.isEmpty()) return;
        syncFields();
        ArrayList<String> selected = new ArrayList<>();
        for (Uri uri : uris) selected.add(uri.toString());
        PendingPhotoImport pending = PendingPhotoImport.begin(
                draft.id, selected, draft.photos.size(), NotesStore.MAX_PHOTOS);
        if (pending == null) return;
        pendingPhotos = pending;
        startPhotoImport(pending);
    }

    /**
     * Copy the selected photos into private storage and attach them to
     * their draft. The selection stays in {@link #pendingPhotos} (and thus
     * in the saved editor state) until a surviving instance attaches it,
     * so recreation mid-copy re-imports instead of losing the photos;
     * a destroyed instance only discards its own copies.
     */
    private void startPhotoImport(PendingPhotoImport pending) {
        final int request = generation;
        // Snapshot the draft's photos so a re-picked source file can be
        // recognised by its copy's content, not by a fresh internal id
        // (#220); the source URI itself is never stored.
        final ArrayList<String> alreadyInDraft = draft == null
                ? new ArrayList<>() : new ArrayList<>(draft.photos);
        setBusy(true);
        IO.execute(() -> {
            ArrayList<String> added = new ArrayList<>();
            int rejected = 0;
            int duplicateCount = 0;
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                // Content fingerprints already in the draft, so a
                // re-picked source file is recognised by its copy
                // (#220); kept copies join the set as they land.
                java.util.HashSet<String> presentPrints = new java.util.HashSet<>();
                for (String id : alreadyInDraft) {
                    String print = store.photoFingerprint(id);
                    if (print != null && !print.trim().isEmpty()) presentPrints.add(print);
                }
                for (String uri : pending.uris) {
                    // Slots are spent only by photos that will actually
                    // attach: keep trying fallbacks after a read
                    // failure (#217) and after a duplicate (#352),
                    // stop as soon as the free slots are filled.
                    if (pending.full(added.size())) break;
                    String copy;
                    try {
                        copy = store.importPhoto(Uri.parse(uri));
                    } catch (IOException | RuntimeException e) {
                        rejected++;
                        continue;
                    }
                    String print = store.photoFingerprint(copy);
                    if (PendingPhotoImport.alreadyPresent(presentPrints, print)) {
                        duplicateCount++;
                        store.cleanupPhotos(java.util.Collections.singletonList(copy));
                        continue;
                    }
                    if (print != null && !print.trim().isEmpty()) presentPrints.add(print);
                    added.add(copy);
                }
            } catch (RuntimeException e) {
                rejected++;
            }
            final int failed = rejected;
            final int duplicates = duplicateCount;
            runOnUiThread(() -> {
                if (!alive() || generation != request || draft == null
                        || !pending.belongsTo(draft.id)) {
                    discardUnattached(added);
                    return;
                }
                PendingPhotoImport.Attach attach = pending.attach(
                        draft.photos, added, NotesStore.MAX_PHOTOS);
                int attached = attach.photos.size() - draft.photos.size();
                draft.photos.clear();
                draft.photos.addAll(attach.photos);
                discardUnattached(attach.discarded);
                if (pendingPhotos == pending) pendingPhotos = null;
                setBusy(false);
                drawEditor();
                if (attached <= 0 && duplicates > 0 && failed == 0) {
                    toast("这张照片已在游记中，未重复添加。");
                } else if (attached <= 0 && (failed > 0 || pending.overflow)) {
                    toast("未能添加照片，请重新选择。");
                } else if (failed > 0) {
                    toast("有照片未能添加，可重新选择。");
                } else if (duplicates > 0) {
                    toast("有照片已在游记中，未重复添加。");
                } else if (pending.overflow || !attach.discarded.isEmpty()) {
                    toast("有照片未加入（每篇最多六张）。");
                }
            });
        });
    }

    private void importNote(Uri selection) {
        if (busy || importGateHeld() || draft != null
                || !"content".equals(selection.getScheme())) return;
        // The outcome is retained across recreation (#400): rotating
        // while the file is read/parsed no longer swallows the result
        // or the error, and the import itself runs exactly once.
        PendingNoteImport pending = new PendingNoteImport();
        retainedNoteImport = pending;
        attachedNoteImport = pending;
        setBusy(true);
        pending.attach(noteImportWakeup);
        IO.execute(() -> {
            PendingNoteImport.Outcome outcome;
            try {
                new NoteTransfer(getApplicationContext()).importFrom(selection);
                outcome = PendingNoteImport.Outcome.SUCCESS;
            } catch (NoteExchange.ReadFailed e) {
                // The provider could not open or finish reading the
                // file (#467); it was never judged invalid, so advise
                // retrying the same file, retained across recreation
                // like every other outcome (#400).
                outcome = PendingNoteImport.Outcome.READ_FAILURE;
            } catch (NoteTransfer.SaveFailed e) {
                // The file was valid; only the local write failed, so
                // do not send the user to pick another file (#361).
                // The distinct outcome is retained like any other
                // (#400), so rotation cannot downgrade it to the
                // invalid-file advice.
                outcome = PendingNoteImport.Outcome.SAVE_FAILURE;
            } catch (IOException | RuntimeException e) {
                outcome = PendingNoteImport.Outcome.FAILURE;
            }
            pending.complete(outcome);
        });
    }

    /** Show the retained import outcome once, on whichever instance is alive. */
    private void deliverNoteImportOutcome() {
        if (!alive() || attachedNoteImport == null) return;
        PendingNoteImport.Outcome outcome = attachedNoteImport.outcome();
        if (outcome == null || !attachedNoteImport.tryConsume()) return;
        if (retainedNoteImport == attachedNoteImport) retainedNoteImport = null;
        attachedNoteImport = null;
        if (outcome == PendingNoteImport.Outcome.SUCCESS) {
            showList();
            toast("游记已导入。");
        } else if (outcome == PendingNoteImport.Outcome.SAVE_FAILURE) {
            setBusy(false);
            toast("游记文件有效，但未能保存到本机。请检查存储空间后重试。");
        } else if (outcome == PendingNoteImport.Outcome.READ_FAILURE) {
            setBusy(false);
            toast("未能读取所选文件，文件提供器可能暂时中断。请稍后用同一个文件重试。");
        } else {
            setBusy(false);
            toast("未能导入。请选择有效的旅行游记 JSON（不超过 4 MB）。");
        }
    }

    private void exportNote(String token, Uri document) {
        // The outcome is retained across recreation (#453): rotating
        // while the file is written no longer swallows the result,
        // and the write itself runs exactly once.
        PendingExportWrite pending = new PendingExportWrite();
        retainedExportWrite = pending;
        attachedExportWrite = pending;
        setBusy(true);
        pending.attach(exportWriteWakeup);
        IO.execute(() -> {
            boolean success;
            try {
                new NoteTransfer(getApplicationContext()).writePrepared(token, document);
                success = true;
            } catch (IOException | RuntimeException e) {
                success = false;
            }
            pending.complete(success);
        });
    }

    /** Show the retained export-write outcome once, on whichever instance is alive. */
    private void deliverExportWriteOutcome() {
        if (!alive() || attachedExportWrite == null) return;
        Boolean outcome = attachedExportWrite.outcome();
        if (outcome == null || !attachedExportWrite.tryConsume()) return;
        if (retainedExportWrite == attachedExportWrite) retainedExportWrite = null;
        attachedExportWrite = null;
        // A submitted delete/save keeps the editor busy on its own;
        // only the export write releases busy here.
        if (pendingDelete == null && pendingSave == null) setBusy(false);
        toast(outcome ? "游记已导出。"
            : "未能导出，所选文件可能为空或不完整。");
    }

    private void loadPhoto(ImageView picture, String id) {
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                Bitmap bitmap = store.loadPreview(id, dp(76));
                if (bitmap == null) return;
                runOnUiThread(() -> {
                    if (alive() && picture.isAttachedToWindow()) picture.setImageBitmap(bitmap);
                    else bitmap.recycle();
                });
            } catch (RuntimeException ignored) {
                // A missing photo leaves the removable placeholder.
            }
        });
    }

    private void openPhoto(String photoId) {
        // A second tap while the first load is in flight (or its dialog
        // is showing) must not queue a second identical preview (#344).
        if (busy || !photoPreview.tryBegin(photoId)) return;
        final int request = generation;
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                Bitmap bitmap = store.loadPreview(photoId, 1440);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) {
                        photoPreview.finish(photoId);
                        if (bitmap != null) bitmap.recycle();
                        return;
                    }
                    if (bitmap == null) {
                        photoPreview.finish(photoId);
                        toast("找不到此照片。");
                        return;
                    }
                    ImageView full = new ImageView(this);
                    full.setAdjustViewBounds(true);
                    full.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    full.setContentDescription("笔记照片");
                    full.setImageBitmap(bitmap);
                    AlertDialog preview = new AlertDialog.Builder(this).setView(full)
                            .setPositiveButton("关闭", null).create();
                    // Closing once returns to the note; the same photo
                    // can then be opened again.
                    preview.setOnDismissListener(dialog -> photoPreview.finish(photoId));
                    preview.show();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    photoPreview.finish(photoId);
                    if (alive() && generation == request) toast("暂时无法打开照片。");
                });
            }
        });
    }

    private void removePhoto(String id) {
        if (busy || draft == null || draft.imported) return;
        syncFields();
        draft.photos.remove(id);
        if (!draft.originalPhotos.contains(id)) discardUnattached(Collections.singletonList(id));
        drawEditor();
    }

    private void save() {
        if (busy || draft == null || draft.imported) return;
        syncFields();
        pendingSave = PendingNoteSave.begin(draft.id, draft.existing, draft.title, draft.body,
                draft.pin == null ? null : draft.pin.id,
                draft.pin == null ? null : draft.pin.label, draft.photos);
        if (pendingSave != null) runSave();
    }

    /**
     * Runs the submitted save. Safe to re-run after recreation: the
     * store write is idempotent for the same id and content, and
     * {@link #pendingSave} stays in saved state until a live instance
     * observes the outcome, so a rotation mid-save neither loses the
     * completion nor prompts to discard already-submitted content
     * (issue #193). On failure the pending save clears and the editor
     * stays open with its content, ready to retry.
     */
    private void runSave() {
        final PendingNoteSave pending = pendingSave;
        setBusy(true);
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                store.save(pending.noteId, pending.existing, pending.title, pending.body,
                        pinOrNull(pending.pinId, pending.pinLabel), pending.photos);
                runOnUiThread(() -> {
                    if (!alive() || pendingSave != pending) return;
                    pendingSave = null;
                    showList();
                });
            } catch (NotesStore.DeletedException deleted) {
                runOnUiThread(() -> {
                    if (!alive() || pendingSave != pending) return;
                    pendingSave = null;
                    showList();
                    toast(deleted.getMessage());
                });
            } catch (IllegalArgumentException invalid) {
                runOnUiThread(() -> {
                    if (!alive() || pendingSave != pending) return;
                    pendingSave = null;
                    failSave(pending, invalid.getMessage());
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (!alive() || pendingSave != pending) return;
                    pendingSave = null;
                    failSave(pending, "未能保存笔记，请重试。");
                });
            }
        });
    }

    /**
     * A submitted save failed: keep the content, unbusy the editor and
     * redraw it so candidates a pins retry loaded during the save are
     * offered too (#439). Bound to the save's own draft, never to a
     * redraw generation.
     */
    private void failSave(PendingNoteSave pending, String message) {
        if (draft != null && pending.belongsTo(draft.id) && !draft.imported) {
            syncFields();
            drawEditor();
        }
        setBusy(false);
        toast(message);
    }

    private void confirmDelete() {
        if (busy || draft == null) return;
        new AlertDialog.Builder(this).setTitle("删除这条笔记？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, which) -> {
                    pendingDelete = PendingNoteDelete.begin(draft.id);
                    if (pendingDelete != null) runDelete();
                }).show();
    }

    /**
     * Runs the confirmed deletion. Safe to re-run after recreation: the
     * store delete is idempotent, and {@link #pendingDelete} stays in
     * saved state until a live instance observes the outcome, so a
     * rotation mid-delete neither loses it nor revives the editor.
     */
    private void runDelete() {
        final PendingNoteDelete pending = pendingDelete;
        final int request = generation;
        final List<String> photos = draft != null && pending.belongsTo(draft.id)
                ? draft.pendingPhotos() : Collections.emptyList();
        setBusy(true);
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                store.delete(pending.noteId);
                discardUnattached(photos);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
                    pendingDelete = null;
                    showList();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
                    pendingDelete = null;
                    fail(request, "未能删除笔记，请重试。");
                });
            }
        });
    }

    private void closeEditor() {
        if (busy || draft == null) return;
        syncFields();
        if (!draft.dirty()) {
            abandon();
            return;
        }
        new AlertDialog.Builder(this).setTitle("放弃未保存的修改？")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃", (d, which) -> abandon()).show();
    }

    private void abandon() {
        discardUnattached(draft.pendingPhotos());
        showList();
    }

    private void discardUnattached(List<String> photos) {
        if (photos.isEmpty()) return;
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                store.cleanupPhotos(photos);
            } catch (RuntimeException ignored) {
                // Maintenance retries after the grace period.
            }
        });
    }

    private void syncFields() {
        if (draft == null || titleField == null || bodyField == null) return;
        draft.title = titleField.getText().toString();
        draft.body = bodyField.getText().toString();
    }

    private boolean alive() { return !isDestroyed() && !isFinishing(); }

    private void fail(int request, String message) {
        if (!alive() || generation != request) return;
        setBusy(false);
        toast(message);
    }

    private void updatePrimaryAction() {
        // While the file picker is outstanding, disable only the list's
        // import action. Editor actions and existing transfer rules are
        // governed by their own normal busy state.
        if (primaryAction != null)
            primaryAction.setEnabled(!busy && (draft != null || importPickerRequest == 0));
    }

    private void setBusy(boolean pending) {
        busy = pending;
        updatePrimaryAction();
        if (titleField != null) titleField.setEnabled(!pending);
        if (bodyField != null) bodyField.setEnabled(!pending);
    }

    private void header(String left, View.OnClickListener leftAction, String right,
                        View.OnClickListener rightAction) {
        toolbar.removeAllViews();
        // Shared glass back disc (#46) for 返回; the editor's 取消 keeps
        // its text label because it discards edits rather than navigating.
        if ("返回".equals(left)) {
            toolbar.addView(TravelUi.backButton(this, false, () -> leftAction.onClick(toolbar)));
        } else {
            toolbar.addView(action(left, ACCENT, leftAction),
                new LinearLayout.LayoutParams(-2, dp(48)));
        }
        toolbar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        primaryAction = action(right, ACCENT, rightAction);
        primaryAction.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toolbar.addView(primaryAction, new LinearLayout.LayoutParams(-2, dp(48)));
    }

    private TextView label(String text, float size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (strong) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private TextView action(String title, int color, View.OnClickListener listener) {
        TextView button = label(title, 16, color, false);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPadding(dp(13), 0, dp(13), 0);
        button.setMinHeight(dp(44));
        button.setBackground(tappable(Color.TRANSPARENT, 16));
        button.setFocusable(true);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        button.setOnClickListener(listener);
        return button;
    }

    private void add(View view, int height, int bottomDp) {
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
        row.bottomMargin = dp(bottomDp);
        content.addView(view, row);
    }

    /** Standalone full-width action on a white card row. */
    private TextView actionRow(String title, int color, View.OnClickListener listener) {
        TextView row = action(title, color, listener);
        row.setPadding(dp(18), 0, dp(18), 0);
        row.setBackground(tappable(Color.WHITE, 16));
        return row;
    }

    private GradientDrawable paper(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        if (color == Color.WHITE) shape.setStroke(dp(1), 0x140e222b);
        return shape;
    }

    private RippleDrawable tappable(int color, int radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(PALE_BLUE), paper(color, radiusDp),
                paper(Color.WHITE, radiusDp));
    }

    private int dp(int dp) { return Math.round(dp * getResources().getDisplayMetrics().density); }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private static NotesStore.Pin pinOrNull(String id, String label) {
        if (id == null || label == null) return null;
        try {
            return new NotesStore.Pin(id, label);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static final class Draft {
        final String id;
        final boolean existing;
        boolean imported;
        String receivedPlace;
        final String originalTitle;
        final String originalBody;
        final NotesStore.Pin originalPin;
        final ArrayList<String> originalPhotos;
        String title;
        String body;
        NotesStore.Pin pin;
        final ArrayList<String> photos;

        Draft(String id, boolean existing, String title, String body, NotesStore.Pin pin, List<String> photos) {
            this.id = id;
            this.existing = existing;
            this.originalTitle = this.title = title;
            this.originalBody = this.body = body;
            this.originalPin = this.pin = pin;
            this.originalPhotos = new ArrayList<>(photos);
            this.photos = new ArrayList<>(photos);
        }

        boolean dirty() {
            return !originalTitle.equals(title) || !originalBody.equals(body)
                    || !Objects.equals(originalPin, pin) || !originalPhotos.equals(photos);
        }

        List<String> pendingPhotos() {
            List<String> pending = new ArrayList<>(photos);
            pending.removeAll(originalPhotos);
            return pending;
        }

        Bundle snapshot() {
            Bundle out = new Bundle();
            out.putString("id", id);
            out.putBoolean("existing", existing);
            out.putBoolean("imported", imported);
            out.putString("receivedPlace", receivedPlace);
            out.putString("originalTitle", originalTitle);
            out.putString("originalBody", originalBody);
            out.putStringArrayList("originalPhotos", new ArrayList<>(originalPhotos));
            putPin(out, "originalPin", originalPin);
            out.putString("title", title);
            out.putString("body", body);
            out.putStringArrayList("photos", new ArrayList<>(photos));
            putPin(out, "pin", pin);
            return out;
        }

        static Draft restore(Bundle saved) {
            ArrayList<String> originals = saved.getStringArrayList("originalPhotos");
            Draft result = new Draft(saved.getString("id"), saved.getBoolean("existing"),
                    saved.getString("originalTitle", ""), saved.getString("originalBody", ""),
                    getPin(saved, "originalPin"), originals == null ? new ArrayList<>() : originals);
            result.imported = saved.getBoolean("imported");
            result.receivedPlace = saved.getString("receivedPlace");
            result.title = saved.getString("title", "");
            result.body = saved.getString("body", "");
            result.pin = getPin(saved, "pin");
            ArrayList<String> current = saved.getStringArrayList("photos");
            result.photos.clear();
            if (current != null) result.photos.addAll(current);
            return result;
        }

        private static void putPin(Bundle bundle, String key, NotesStore.Pin pin) {
            if (pin == null) return;
            bundle.putString(key + "Id", pin.id);
            bundle.putString(key + "Label", pin.label);
        }

        private static NotesStore.Pin getPin(Bundle b, String key) {
            return pinOrNull(b.getString(key + "Id"), b.getString(key + "Label"));
        }
    }
}
