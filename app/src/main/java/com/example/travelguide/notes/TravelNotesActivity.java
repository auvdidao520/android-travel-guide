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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Device-local travel journal. This screen does not create or require a login session. */
public final class TravelNotesActivity extends Activity {
    public static final String EXTRA_OPEN_NEW = "com.example.travelguide.notes.OPEN_NEW";
    public static final String EXTRA_RESULT_ACTION = "com.example.travelguide.notes.RESULT_ACTION";
    public static final String ACTION_VIEW_PIN = "com.example.travelguide.notes.VIEW_PIN";
    public static final String EXTRA_PIN_ID = "com.example.travelguide.notes.PIN_ID";
    public static final String EXTRA_PIN_LABEL = "com.example.travelguide.notes.PIN_LABEL";
    private static final String EXTRA_PIN_IDS = "com.example.travelguide.notes.PIN_IDS";
    private static final String EXTRA_PIN_LABELS = "com.example.travelguide.notes.PIN_LABELS";
    private static final int CHOOSE_PHOTOS = 808;
    private static final int IMPORT_NOTE = 809;
    private static final int EXPORT_NOTE = 810;
    private static final int BACKGROUND = 0xfff2f2f7;
    private static final int INK = 0xff17171c;
    private static final int MUTED = 0xff62626e;
    private static final int ACCENT = 0xff0063ca;
    private static final int PALE_BLUE = 0xffe7f1ff;
    private static final int DESTRUCTIVE = 0xffb3262e;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private final ArrayList<NotesStore.Pin> knownPins = new ArrayList<>();
    private LinearLayout frame;
    private LinearLayout toolbar;
    private LinearLayout content;
    private ScrollView scroll;
    private EditText titleField;
    private EditText bodyField;
    private TextView primaryAction;
    private Draft draft;
    private String pendingExport;
    private boolean busy;
    private int generation;

    public static Intent newForPin(Context context, String pinId, String pinLabel) {
        NotesStore.Pin pin = new NotesStore.Pin(pinId, pinLabel);
        return new Intent(context, TravelNotesActivity.class)
                .putExtra(EXTRA_OPEN_NEW, true)
                .putExtra(EXTRA_PIN_ID, pin.id)
                .putExtra(EXTRA_PIN_LABEL, pin.label);
    }

    /** Optional: callers can supply the current local saved pins. Pass an Intent owned by this app. */
    public static Intent withSavedPins(Intent intent, List<NotesStore.Pin> pins) {
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (NotesStore.Pin pin : pins) {
            if (ids.size() >= 100) break;
            ids.add(pin.id);
            labels.add(pin.label);
        }
        return intent.putStringArrayListExtra(EXTRA_PIN_IDS, ids)
                .putStringArrayListExtra(EXTRA_PIN_LABELS, labels);
    }

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (getActionBar() != null) getActionBar().hide();
        setTitle("旅行笔记");
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        unpackPins();

        frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setBackgroundColor(BACKGROUND);
        frame.setFitsSystemWindows(true);
        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(14), 0, dp(14), 0);
        frame.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(52)));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(32));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        frame.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(frame);

        pendingExport = savedState == null ? null : savedState.getString("pendingExport");
        final String retainedExport = pendingExport;
        IO.execute(() -> {
            new NoteTransfer(getApplicationContext()).prune(retainedExport);
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                store.pruneAbandonedPhotos();
            } catch (RuntimeException ignored) {
                // Old unreferenced copies are maintenance only; saved notes stay accessible.
            }
        });
        Bundle savedDraft = savedState == null ? null : savedState.getBundle("editor");
        if (savedDraft != null) {
            draft = Draft.restore(savedDraft);
            drawEditor();
        } else if (savedState == null && getIntent().getBooleanExtra(EXTRA_OPEN_NEW, false)) {
            startDraft(pinOrNull(getIntent().getStringExtra(EXTRA_PIN_ID),
                    getIntent().getStringExtra(EXTRA_PIN_LABEL)));
        } else {
            showList();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        syncFields();
        if (draft != null) out.putBundle("editor", draft.snapshot());
        out.putString("pendingExport", pendingExport);
        super.onSaveInstanceState(out);
    }

    @Override public void onBackPressed() {
        if (busy) return;
        if (draft == null) super.onBackPressed();
        else closeEditor();
    }

    private void unpackPins() {
        ArrayList<String> ids = getIntent().getStringArrayListExtra(EXTRA_PIN_IDS);
        ArrayList<String> labels = getIntent().getStringArrayListExtra(EXTRA_PIN_LABELS);
        if (ids == null || labels == null) return;
        for (int i = 0; i < Math.min(100, Math.min(ids.size(), labels.size())); i++) {
            NotesStore.Pin pin = pinOrNull(ids.get(i), labels.get(i));
            if (pin != null && knownPins.stream().noneMatch(old -> old.id.equals(pin.id))) knownPins.add(pin);
        }
    }

    private void showList() {
        draft = null;
        busy = false;
        titleField = null;
        bodyField = null;
        final int request = ++generation;
        header("返回", v -> finish(), "新建", v -> startDraft(null));
        showListTitle();
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                List<NotesStore.Note> notes = store.list();
                runOnUiThread(() -> {
                    if (!alive() || generation != request || draft != null) return;
                    showListTitle();
                    if (notes.isEmpty()) addEmptyRow();
                    for (NotesStore.Note item : notes) addNoteRow(item);
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (!alive() || generation != request || draft != null) return;
                    showListTitle();
                    add(action("重试", ACCENT, v -> showList()), dp(44), 0);
                    toast("暂时无法读取笔记。");
                });
            }
        });
    }

    private void showListTitle() {
        content.removeAllViews();
        add(label("旅行笔记", 33, INK, true), -2, 7);
        add(action("导入游记", ACCENT, v -> chooseImport()), dp(44), 10);
    }

    private void addEmptyRow() {
        TextView empty = label("还没有笔记", 16, MUTED, false);
        empty.setGravity(Gravity.CENTER);
        empty.setBackground(paper(Color.WHITE, 19));
        add(empty, dp(96), 0);
    }

    private void addNoteRow(NotesStore.Note note) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(tappable(Color.WHITE, 19));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openNote(note.id));

        TextView title = label(note.title.isEmpty() ? "未命名笔记" : note.title, 19, INK, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title);
        if (!note.body.isEmpty()) {
            TextView excerpt = label(note.body, 15, MUTED, false);
            excerpt.setMaxLines(2);
            excerpt.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(excerpt);
        }
        String when = android.text.format.DateFormat.getDateFormat(this).format(new Date(note.updatedAt));
        TextView details = label(note.imported ? "收到的游记 · " + when : when,
                13, note.imported ? ACCENT : MUTED, false);
        details.setPadding(0, dp(7), 0, 0);
        card.addView(details);
        if (note.receivedPlace != null) {
            card.addView(label(note.receivedPlace, 14, MUTED, false));
        }
        if (note.pin != null) {
            if (canReturnPin()) {
                TextView pin = action(note.pin.label + "  ›", ACCENT, v -> returnPin(note.pin));
                pin.setPadding(0, 0, 0, 0);
                pin.setContentDescription("在地图上查看 " + note.pin.label);
                card.addView(pin, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            } else {
                card.addView(label(note.pin.label, 14, ACCENT, false));
            }
        }
        add(card, -2, 10);
    }

    private void openNote(String id) {
        if (busy) return;
        setBusy(true);
        final int request = ++generation;
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                NotesStore.Note note = store.find(id);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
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
                runOnUiThread(() -> fail(request, "暂时无法打开这条笔记。"));
            }
        });
    }

    private void startDraft(NotesStore.Pin pin) {
        if (busy) return;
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
        header("取消", v -> closeEditor(), "保存", v -> save());
        content.removeAllViews();
        add(label(current.existing ? "编辑笔记" : "新建笔记", 32, INK, true), -2, 14);
        LinearLayout editor = new LinearLayout(this);
        editor.setOrientation(LinearLayout.VERTICAL);
        editor.setBackground(paper(Color.WHITE, 21));
        editor.setPadding(dp(16), dp(9), dp(16), dp(12));
        titleField = field("标题", current.title, false);
        titleField.setTextSize(22);
        titleField.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        editor.addView(titleField, new LinearLayout.LayoutParams(-1, dp(52)));

        View rule = new View(this);
        rule.setBackgroundColor(0xffe5e5ea);
        editor.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));

        bodyField = field("记录此刻…", current.body, true);
        bodyField.setMinLines(6);
        bodyField.setGravity(Gravity.TOP | Gravity.START);
        bodyField.setPadding(0, dp(13), 0, dp(6));
        editor.addView(bodyField, new LinearLayout.LayoutParams(-1, -2));
        add(editor, -2, 14);

        if (!knownPins.isEmpty() || current.pin != null) {
            String title = current.pin == null ? "关联地点" : "地点： " + current.pin.label;
            TextView chip = action(title, ACCENT, v -> choosePin());
            chip.setMaxLines(2);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            add(chip, -2, 6);
            if (current.pin != null && canReturnPin()) {
                add(action("在地图上查看", ACCENT, v -> returnPin(current.pin)), dp(44), 10);
            }
        }
        drawPhotos(current);
        if (current.existing) {
            add(action("导出游记", ACCENT, v -> chooseExport()), dp(46), 2);
            add(action("删除笔记", DESTRUCTIVE, v -> confirmDelete()), dp(46), 0);
        }
        // Do not launch the keyboard until the user chooses a field.
        content.setFocusableInTouchMode(true);
        if (!titleField.hasFocus() && !bodyField.hasFocus()) content.requestFocus();
    }

    private void drawReceived(Draft current) {
        titleField = null;
        bodyField = null;
        header("返回", v -> closeEditor(), "导出", v -> chooseExport());
        content.removeAllViews();
        add(label("收到的游记", 15, ACCENT, true), -2, 7);
        add(label(current.title.isEmpty() ? "未命名游记" : current.title, 32, INK, true), -2, 10);
        if (current.receivedPlace != null) {
            add(label(current.receivedPlace, 16, MUTED, false), -2, 12);
        }
        if (!current.body.isEmpty()) {
            TextView text = label(current.body, 17, INK, false);
            text.setTextIsSelectable(true);
            text.setPadding(dp(16), dp(14), dp(16), dp(14));
            text.setBackground(paper(Color.WHITE, 18));
            add(text, -2, 16);
        }
        drawPhotos(current);
        add(action("删除收到的游记", DESTRUCTIVE, v -> confirmDelete()), dp(46), 0);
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

    private void choosePin() {
        if (busy || draft == null) return;
        ArrayList<NotesStore.Pin> choices = new ArrayList<>(knownPins);
        if (draft.pin != null && choices.stream().noneMatch(pin -> pin.id.equals(draft.pin.id))) {
            choices.add(draft.pin);
        }
        String[] labels = new String[choices.size() + 1];
        labels[0] = "不关联地点";
        for (int i = 0; i < choices.size(); i++) labels[i + 1] = choices.get(i).label;
        new AlertDialog.Builder(this).setTitle("关联地点").setItems(labels, (dialog, which) -> {
            syncFields();
            draft.pin = which == 0 ? null : choices.get(which - 1);
            drawEditor();
        }).setNegativeButton("取消", null).show();
    }

    private void drawPhotos(Draft current) {
        if (current.imported && current.photos.isEmpty()) return;
        add(label("照片", 19, INK, true), -2, 8);
        if (!current.imported && current.photos.size() < NotesStore.MAX_PHOTOS) {
            add(action("添加照片", ACCENT, v -> choosePhotos()), dp(48), 10);
        }
        for (int index = 0; index < current.photos.size(); index++) {
            final String photoId = current.photos.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(11), dp(8), dp(8), dp(8));
            row.setBackground(paper(Color.WHITE, 15));
            ImageView picture = new ImageView(this);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setBackground(paper(BACKGROUND, 9));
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
        if (busy || draft != null) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain",
                        "application/octet-stream"});
        try {
            startActivityForResult(picker, IMPORT_NOTE);
        } catch (ActivityNotFoundException e) {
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
        String noteId = draft.id;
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
                    setBusy(false);
                    openExportPicker(token);
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> fail(request, "无法准备游记，未创建导出文件。"));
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
        if (requestCode == IMPORT_NOTE) {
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
        if (clips != null) {
            for (int i = 0; i < clips.getItemCount() && uris.size() <= NotesStore.MAX_PHOTOS; i++) {
                Uri uri = clips.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        }
        if (uris.isEmpty()) return;
        syncFields();
        final int available = NotesStore.MAX_PHOTOS - draft.photos.size();
        if (available <= 0) return;
        final int request = generation;
        setBusy(true);
        IO.execute(() -> {
            ArrayList<String> added = new ArrayList<>();
            int rejected = 0;
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                for (Uri uri : uris) {
                    if (added.size() >= available) break;
                    try {
                        added.add(store.importPhoto(uri));
                    } catch (IOException | RuntimeException e) {
                        rejected++;
                    }
                }
            } catch (RuntimeException e) {
                rejected++;
            }
            final boolean incomplete = rejected > 0 || uris.size() > available;
            runOnUiThread(() -> {
                if (!alive() || generation != request || draft == null) {
                    discardUnattached(added);
                    return;
                }
                draft.photos.addAll(added);
                setBusy(false);
                drawEditor();
                if (incomplete) toast(added.isEmpty() ? "未能添加照片。" : "有照片未加入（每篇最多六张）。");
            });
        });
    }

    private void importNote(Uri selection) {
        if (busy || draft != null || !"content".equals(selection.getScheme())) return;
        final int request = generation;
        setBusy(true);
        IO.execute(() -> {
            try {
                new NoteTransfer(getApplicationContext()).importFrom(selection);
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> fail(request, "未能导入。请选择有效的旅行游记 JSON（不超过 4 MB）。"));
                return;
            }
            runOnUiThread(() -> {
                if (!alive() || generation != request) return;
                showList();
                toast("游记已导入。");
            });
        });
    }

    private void exportNote(String token, Uri document) {
        final int request = generation;
        setBusy(true);
        IO.execute(() -> {
            try {
                new NoteTransfer(getApplicationContext()).writePrepared(token, document);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
                    setBusy(false);
                    toast("游记已导出。");
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> fail(request, "未能导出，所选文件可能为空或不完整。"));
            }
        });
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
        if (busy) return;
        final int request = generation;
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                Bitmap bitmap = store.loadPreview(photoId, 1440);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) {
                        if (bitmap != null) bitmap.recycle();
                        return;
                    }
                    if (bitmap == null) {
                        toast("找不到此照片。");
                        return;
                    }
                    ImageView full = new ImageView(this);
                    full.setAdjustViewBounds(true);
                    full.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    full.setContentDescription("笔记照片");
                    full.setImageBitmap(bitmap);
                    new AlertDialog.Builder(this).setView(full).setPositiveButton("关闭", null).show();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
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
        final String id = draft.id;
        final String title = draft.title;
        final String body = draft.body;
        final NotesStore.Pin pin = draft.pin;
        final List<String> photos = new ArrayList<>(draft.photos);
        final int request = generation;
        setBusy(true);
        IO.execute(() -> {
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                store.save(id, title, body, pin, photos);
                runOnUiThread(() -> {
                    if (!alive() || generation != request) return;
                    showList();
                });
            } catch (IllegalArgumentException invalid) {
                runOnUiThread(() -> fail(request, invalid.getMessage()));
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> fail(request, "未能保存笔记，请重试。"));
            }
        });
    }

    private void confirmDelete() {
        if (busy || draft == null) return;
        new AlertDialog.Builder(this).setTitle("删除这条笔记？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, which) -> {
                    final int request = generation;
                    final String noteId = draft.id;
                    final List<String> photos = draft.pendingPhotos();
                    setBusy(true);
                    IO.execute(() -> {
                        try (NotesStore store = new NotesStore(getApplicationContext())) {
                            store.delete(noteId);
                            discardUnattached(photos);
                            runOnUiThread(() -> {
                                if (alive() && generation == request) showList();
                            });
                        } catch (RuntimeException e) {
                            runOnUiThread(() -> fail(request, "未能删除笔记，请重试。"));
                        }
                    });
                }).show();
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

    private void setBusy(boolean pending) {
        busy = pending;
        if (primaryAction != null) primaryAction.setEnabled(!pending);
        if (titleField != null) titleField.setEnabled(!pending);
        if (bodyField != null) bodyField.setEnabled(!pending);
    }

    private void header(String left, View.OnClickListener leftAction, String right,
                        View.OnClickListener rightAction) {
        toolbar.removeAllViews();
        toolbar.addView(action(left, ACCENT, leftAction), new LinearLayout.LayoutParams(-2, dp(48)));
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
        button.setBackground(tappable(Color.TRANSPARENT, 11));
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

    private GradientDrawable paper(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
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
