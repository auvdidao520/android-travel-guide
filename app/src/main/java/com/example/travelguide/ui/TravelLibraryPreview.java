package com.example.travelguide.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.travelguide.R;
import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.itinerary.ItineraryRoute;
import com.example.travelguide.notes.NotesStore;
import com.example.travelguide.places.SavedPlaceLinks;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Executor;

/** Read-only, bounded previews of the same device-local records shown by the three libraries. */
public final class TravelLibraryPreview extends LinearLayout {
    private static final int LIMIT = 3;
    private final Activity host;
    private final Executor io;
    private final List<Section> sections = new ArrayList<>();
    private Disclosure expanded;
    private int generation;

    public TravelLibraryPreview(Activity host, Executor io, OnClickListener history,
            OnClickListener places, OnClickListener journal) {
        super(host);
        this.host = host;
        this.io = io;
        setOrientation(VERTICAL);
        setBackground(TravelUi.fill(TravelUi.PANEL, dp(17)));
        setPadding(dp(4), dp(2), dp(4), dp(2));
        section("历史行程", "全部历史行程", R.drawable.ico_history, "还没有保存行程", this::trips, history);
        section("收藏地点", "全部收藏地点", R.drawable.ico_bookmark, "还没有收藏地点", this::places, places);
        section("游记", "全部游记", R.drawable.ico_journal, "还没有游记", this::notes, journal);
    }

    private void section(String label, String all, int icon, String empty, Loader loader, OnClickListener open) {
        LinearLayout box = TravelUi.column(host);
        if (!sections.isEmpty()) TravelUi.separator(host, this);
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), 0, 0, 0);
        header.addView(TravelUi.heading(host, label, 14), new LayoutParams(0, -2, 1));
        var action = TravelUi.iconButton(host, R.drawable.ico_next, all, 0, TravelUi.SECONDARY);
        action.setOnClickListener(open);
        header.addView(action, new LayoutParams(dp(48), dp(48)));
        box.addView(header);
        LinearLayout rows = TravelUi.column(host);
        box.addView(rows);
        rows.addView(status("正在读取…"));
        sections.add(new Section(rows, icon, empty, loader));
        addView(box, new LayoutParams(-1, -2));
    }

    public void refresh() {
        int request = ++generation;
        Context app = host.getApplicationContext();
        for (Section section : sections) {
            io.execute(() -> {
                List<Entry> entries;
                try {
                    entries = section.loader.read(app);
                } catch (JSONException | RuntimeException failed) {
                    entries = null;
                }
                List<Entry> result = entries;
                host.runOnUiThread(() -> {
                    if (request != generation || host.isFinishing() || host.isDestroyed()) return;
                    if (expanded != null && expanded.getParent() == section.rows) expanded = null;
                    section.rows.removeAllViews();
                    if (result == null) {
                        TextView failed = status("暂时无法读取 · 点此重试");
                        failed.setFocusable(true);
                        failed.setOnClickListener(v -> refresh());
                        section.rows.addView(failed);
                    } else if (result.isEmpty()) {
                        section.rows.addView(status(section.empty));
                    } else {
                        for (Entry entry : result) section.rows.addView(new Disclosure(entry, section.icon));
                    }
                });
            });
        }
    }

    public void invalidatePendingRead() { ++generation; }

    private TextView status(String value) {
        TextView view = TravelUi.text(host, value, 13, TravelUi.SECONDARY, false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinHeight(dp(36));
        view.setPadding(dp(12), 0, dp(12), dp(6));
        return view;
    }

    private List<Entry> trips(Context app) {
        try (DeviceItineraryStore store = new DeviceItineraryStore(app)) {
            List<Entry> entries = new ArrayList<>();
            for (var trip : store.list(LIMIT)) {
                String meta = when(trip.createdAt);
                if (trip.demo) meta += " · 本地示例";
                List<ItineraryRoute.Stop> stops = trip.savedStops();
                String detail = trip.snapshot;
                if (!stops.isEmpty()) {
                    meta += " · " + stops.size() + " 站";
                    List<String> names = new ArrayList<>();
                    for (int i = 0; i < stops.size(); i++) names.add((i + 1) + ". " + stops.get(i).name);
                    detail = String.join("\n", names); // Current order, not the obsolete planner snapshot.
                }
                entries.add(new Entry(trip.title, meta, detail));
            }
            return entries;
        }
    }

    private List<Entry> places(Context app) throws JSONException {
        List<Entry> entries = new ArrayList<>();
        for (var place : SavedPlaceLinks.recent(app, LIMIT)) {
            String meta = place.category() + " · " + value(place.address(), "地址未提供");
            if (place.demo()) meta = "本地示例 · " + meta;
            String detail = place.description().trim();
            if (!place.hours().trim().isEmpty()) {
                if (!detail.isEmpty()) detail += "\n";
                detail += "开放时间：" + place.hours();
            }
            entries.add(new Entry(place.name(), meta, detail));
        }
        return entries;
    }

    private List<Entry> notes(Context app) {
        try (NotesStore store = new NotesStore(app)) {
            List<Entry> entries = new ArrayList<>();
            for (var note : store.list(LIMIT)) {
                String date = when(note.updatedAt);
                if (note.imported) date = "收到的游记 · " + date;
                String place = note.pin != null ? note.pin.label : note.receivedPlace;
                String body = note.body.trim();
                String meta = body.isEmpty() ? date : body.split("\n", 2)[0];
                String detail = body.isEmpty() ? value(place == null ? "" : place, "")
                    : date + (place == null ? "" : "\n" + place) + "\n\n" + body;
                entries.add(new Entry(value(note.title, "未命名游记"), meta, detail));
            }
            return entries;
        }
    }

    private String when(long date) { return DateFormat.getDateFormat(host).format(new Date(date)); }
    private static String value(String text, String fallback) { return text.trim().isEmpty() ? fallback : text; }
    private int dp(int n) { return TravelUi.dp(host, n); }

    private interface Loader { List<Entry> read(Context app) throws JSONException; }
    private record Section(LinearLayout rows, int icon, String empty, Loader loader) {}
    private record Entry(String title, String summary, String detail) {}

    private final class Disclosure extends LinearLayout {
        private final LinearLayout button;
        private final TextView text;
        private final ImageView arrow;

        Disclosure(Entry entry, int icon) {
            super(host);
            setOrientation(VERTICAL);
            TravelUi.separator(host, this);
            button = new LinearLayout(host);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setMinimumHeight(dp(56));
            button.setPadding(dp(12), dp(8), dp(12), dp(8));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3391b9ff),
                null, TravelUi.fill(TravelUi.WHITE, dp(12))));
            if (!entry.detail.isEmpty()) {
                button.setFocusable(true);
                if (Build.VERSION.SDK_INT >= 28) button.setScreenReaderFocusable(true);
                button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(view, info);
                        info.setClassName(Button.class.getName());
                    }
                });
                button.setOnClickListener(v -> {
                    boolean open = expanded != this;
                    if (expanded != null) expanded.setExpanded(false);
                    expanded = open ? this : null;
                    if (open) setExpanded(true);
                });
            }
            ImageView leading = decoration(icon, TravelUi.INK);
            LayoutParams leadingParams = new LayoutParams(dp(19), dp(19));
            leadingParams.setMarginEnd(dp(11));
            button.addView(leading, leadingParams);
            LinearLayout labels = TravelUi.column(host);
            labels.addView(label(entry.title, 15, TravelUi.INK, true));
            labels.addView(label(entry.summary, 13, TravelUi.SECONDARY, false));
            button.addView(labels, new LayoutParams(0, -2, 1));
            arrow = decoration(R.drawable.ico_disclosure, TravelUi.SECONDARY);
            if (entry.detail.isEmpty()) arrow.setVisibility(INVISIBLE);
            LayoutParams arrowParams = new LayoutParams(dp(16), dp(16));
            arrowParams.setMarginStart(dp(10));
            button.addView(arrow, arrowParams);
            addView(button);
            text = TravelUi.text(host, entry.detail, 14, TravelUi.INK, false);
            text.setPaddingRelative(dp(42), dp(1), dp(12), dp(10));
            addView(text);
            setExpanded(false);
        }

        private ImageView decoration(int icon, int color) {
            ImageView image = new ImageView(host);
            image.setImageResource(icon);
            image.setColorFilter(color);
            image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            return image;
        }

        private TextView label(String label, int size, int color, boolean bold) {
            TextView view = TravelUi.text(host, label, size, color, bold);
            view.setMaxLines(2);
            view.setEllipsize(TextUtils.TruncateAt.END);
            return view;
        }

        private void setExpanded(boolean open) {
            text.setVisibility(open ? VISIBLE : GONE);
            arrow.setRotation(open ? 180 : 0);
            if (Build.VERSION.SDK_INT >= 30 && button.isClickable()) {
                button.setStateDescription(open ? "已展开" : "已收起");
            }
        }
    }
}
