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
        section("历史行程", "全部历史行程", R.drawable.ico_history, "还没有保存行程", this::trips, history);
        section("收藏地点", "全部收藏地点", R.drawable.ico_bookmark, "还没有收藏地点", this::places, places);
        section("游记", "全部游记", R.drawable.ico_journal, "还没有游记", this::notes, journal);
    }

    private void section(String label, String all, int icon, String empty, Loader loader, OnClickListener open) {
        LinearLayout box = TravelUi.column(host);
        box.setBackground(TravelUi.outline(host, TravelUi.PANEL, 18));
        box.setPadding(dp(5), 0, dp(5), dp(5));
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(10), 0, dp(3), 0);
        header.addView(TravelUi.heading(host, label, 15), new LayoutParams(0, -2, 1));
        var action = TravelUi.iconButton(host, icon, all, 0, TravelUi.BLUE);
        action.setOnClickListener(open);
        header.addView(action, new LayoutParams(dp(48), dp(48)));
        box.addView(header);
        LinearLayout rows = TravelUi.column(host);
        box.addView(rows);
        rows.addView(status("正在读取…"));
        sections.add(new Section(rows, empty, loader));
        LayoutParams params = new LayoutParams(-1, -2);
        if (sections.size() > 1) params.topMargin = dp(10);
        addView(box, params);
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
                        for (Entry entry : result) section.rows.addView(new Disclosure(entry));
                    }
                });
            });
        }
    }

    public void invalidatePendingRead() { ++generation; }

    private TextView status(String value) {
        TextView view = TravelUi.text(host, value, 13, TravelUi.SECONDARY, false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinHeight(dp(48));
        view.setPadding(dp(10), 0, dp(10), 0);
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
            String detail = value(place.description(), "暂无地点简介");
            if (!place.hours().trim().isEmpty()) detail += "\n开放时间：" + place.hours();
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
                String meta = note.body.trim().isEmpty() ? date : note.body;
                String detail = date + (place == null ? "" : "\n" + place)
                    + "\n\n" + value(note.body, "无文字内容。照片可在游记中查看。");
                entries.add(new Entry(value(note.title, "未命名游记"), meta, detail));
            }
            return entries;
        }
    }

    private String when(long date) { return DateFormat.getDateFormat(host).format(new Date(date)); }
    private static String value(String text, String fallback) { return text.trim().isEmpty() ? fallback : text; }
    private int dp(int n) { return TravelUi.dp(host, n); }

    private interface Loader { List<Entry> read(Context app) throws JSONException; }
    private record Section(LinearLayout rows, String empty, Loader loader) {}
    private record Entry(String title, String summary, String detail) {}

    private final class Disclosure extends LinearLayout {
        private final LinearLayout button;
        private final TextView text;
        private final ImageView arrow;

        Disclosure(Entry entry) {
            super(host);
            setOrientation(VERTICAL);
            TravelUi.separator(host, this);
            button = new LinearLayout(host);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setMinimumHeight(dp(56));
            button.setPadding(dp(10), dp(9), dp(10), dp(9));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3391b9ff),
                null, TravelUi.fill(TravelUi.WHITE, dp(12))));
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
            LinearLayout labels = TravelUi.column(host);
            labels.addView(label(entry.title, 15, TravelUi.INK, true));
            labels.addView(label(entry.summary, 13, TravelUi.SECONDARY, false));
            button.addView(labels, new LayoutParams(0, -2, 1));
            arrow = new ImageView(host);
            arrow.setImageResource(R.drawable.ico_disclosure);
            arrow.setColorFilter(TravelUi.SECONDARY);
            arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams arrowParams = new LayoutParams(dp(16), dp(16));
            arrowParams.setMarginStart(dp(10));
            button.addView(arrow, arrowParams);
            addView(button);
            text = TravelUi.text(host, entry.detail, 14, TravelUi.INK, false);
            text.setPadding(dp(10), dp(3), dp(10), dp(12));
            addView(text);
            setExpanded(false);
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
            if (Build.VERSION.SDK_INT >= 30) button.setStateDescription(open ? "已展开" : "已收起");
        }
    }
}
