package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.ui.TravelUi;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Set;
import java.util.Collections;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ItineraryHistoryActivity extends Activity {
    public static final String LEGACY_ACCOUNT = "legacy_account";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final int PICK_IMPORT = 31, PICK_EXPORT = 32;
    private static final String PENDING_EXPORT = "history_pending_export";
    private boolean legacy, importingOrExporting;
    private byte[] pendingExport;
    private LinearLayout list;
    private Set<Long> scheduled = Collections.emptySet();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        legacy = getIntent().getBooleanExtra(LEGACY_ACCOUNT, false);
        if (state != null && !legacy) pendingExport = state.getByteArray(PENDING_EXPORT);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        ScrollView scroll = new ScrollView(this);
        list = TravelUi.column(this);
        list.setPadding(dp(22), dp(18), dp(22), dp(18));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
        render(null, "正在读取本机行程…");
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        IO.execute(() -> {
            List<DeviceItineraryStore.Entry> values = null;
            Set<Long> layouts = Collections.emptySet();
            String message = "暂时无法读取本机行程。";
            try {
                if (legacy) {
                    try (AccountStore account = new AccountStore(this)) {
                        values = new ArrayList<>();
                        for (AccountStore.SavedItinerary old : account.listItineraries())
                            values.add(new DeviceItineraryStore.Entry(old.title, old.preferences,
                                old.snapshot, old.demo, old.createdAt));
                        message = "这个旧账号还没有历史行程。";
                    }
                } else {
                    try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                        values = store.list();
                        layouts = ItineraryDayStore.savedIds(store);
                        message = "还没有保存过行程。";
                    }
                }
            } catch (RuntimeException ignored) {
                values = null;
            }
            List<DeviceItineraryStore.Entry> display = values;
            String empty = message;
            Set<Long> knownSchedules = layouts;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    scheduled = knownSchedules;
                    render(display, empty);
                }
            });
        });
    }

    private void render(List<DeviceItineraryStore.Entry> entries, String empty) {
        list.removeAllViews();
        Button back = new Button(this);
        back.setText("返回我的");
        TravelUi.soften(this, back, TravelUi.PALE_BLUE, TravelUi.BLUE, 16);
        back.setOnClickListener(v -> finish());
        list.addView(back);
        add(TravelUi.text(this, "历史行程", 31, TravelUi.INK, true), 16);
        if (!legacy) {
            Button importButton = new Button(this);
            importButton.setText("导入行程文件");
            TravelUi.soften(this, importButton, TravelUi.PALE_BLUE, TravelUi.BLUE, 12);
            importButton.setOnClickListener(v -> chooseImport());
            add(importButton, 12);
        }
        if (entries == null || entries.isEmpty()) {
            add(TravelUi.text(this, empty, 16, TravelUi.SECONDARY, false), 23);
            return;
        }
        for (DeviceItineraryStore.Entry item : entries) {
            String time = DateFormat.format("M月d日 HH:mm", item.createdAt).toString();
            LinearLayout card = TravelUi.column(this);
            card.setPadding(dp(16), dp(13), dp(16), dp(13));
            card.setBackground(TravelUi.fill(TravelUi.WHITE, dp(18)));
            card.addView(TravelUi.text(this, item.title, 18, TravelUi.INK, true));
            card.addView(TravelUi.text(this, time + (item.demo ? "  ·  本地示例" : ""),
                13, TravelUi.SECONDARY, false));
            card.setFocusable(true);
            if (item.route != null) {
                Button edit = new Button(this);
                edit.setText("地图行程");
                TravelUi.soften(this, edit, TravelUi.PALE_BLUE, TravelUi.BLUE, 12);
                edit.setOnClickListener(v -> startActivity(ItineraryRouteActivity.open(this, item.id)));
                Button days = new Button(this);
                days.setText("分天安排");
                TravelUi.soften(this, days, TravelUi.PALE_BLUE, TravelUi.BLUE, 12);
                days.setOnClickListener(v -> startActivity(ItineraryDaysActivity.open(this, item.id)));
                if (scheduled.contains(item.id)) {
                    // Day layout freezes route edits (DB trigger); keep a read-only map entry.
                    edit.setText("地图行程（只读）");
                    card.setOnClickListener(v -> days.performClick());
                } else card.setOnClickListener(v -> edit.performClick());
                card.addView(edit);
                card.addView(days);
            } else {
                card.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(item.title)
                    .setMessage((item.demo ? "本地示例\n\n" : "") + item.snapshot
                        + (item.preferences.isEmpty() ? "" : "\n\n偏好：" + item.preferences))
                    .setPositiveButton("关闭", null).show());
            }
            if (!legacy) {
                Button export = new Button(this);
                export.setText("导出行程文件");
                export.setContentDescription("导出行程文件：" + item.title);
                TravelUi.soften(this, export, TravelUi.PALE_BLUE, TravelUi.BLUE, 12);
                export.setOnClickListener(v -> prepareExport(item.id));
                card.addView(export);
            }
            add(card, 12);
        }
    }

    private void add(View view, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(gap);
        list.addView(view, p);
    }

    private void chooseImport() {
        if (legacy || importingOrExporting || pendingExport != null) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/json", "text/plain", "application/octet-stream"});
        importingOrExporting = true;
        try { startActivityForResult(picker, PICK_IMPORT); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            importingOrExporting = false;
            notifyUser("无法打开系统文件选择器。");
        }
    }

    private void prepareExport(long id) {
        if (legacy || importingOrExporting || pendingExport != null) return;
        importingOrExporting = true;
        IO.execute(() -> {
            byte[] data = null;
            boolean dayLayout = false;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                // The exchange file carries a single-day route only; exporting a
                // day-scheduled trip would silently drop its layout, so refuse.
                dayLayout = ItineraryDayStore.hasSchedule(store, id);
                DeviceItineraryStore.Entry item = dayLayout ? null : store.get(id);
                if (item != null) data = ItineraryExchange.encode(item.forExchange());
            } catch (IOException | RuntimeException ignored) { /* Report without exposing saved text. */ }
            byte[] prepared = data;
            boolean refusedForLayout = dayLayout;
            runOnUiThread(() -> {
                if (!active()) return;
                importingOrExporting = false;
                if (refusedForLayout) {
                    notifyUser("此行程已分天安排，导出文件只含单日路线、会丢失分天布局，未导出。");
                    return;
                }
                if (prepared == null) {
                    notifyUser("不能导出此行程，原记录未更改。");
                    return;
                }
                pendingExport = prepared;
                Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "旅行行程.json");
                try { startActivityForResult(picker, PICK_EXPORT); }
                catch (ActivityNotFoundException | SecurityException unavailable) {
                    pendingExport = null;
                    notifyUser("无法打开系统文件选择器。");
                }
            });
        });
    }

    @Override protected void onActivityResult(int request, int outcome, Intent result) {
        super.onActivityResult(request, outcome, result);
        if (legacy) return;
        Uri file = outcome == RESULT_OK && result != null ? result.getData() : null;
        if (request == PICK_IMPORT) {
            importingOrExporting = false;
            if (file != null) importCopy(file);
        } else if (request == PICK_EXPORT) {
            byte[] payload = pendingExport;
            pendingExport = null;
            if (file != null && payload != null) writeExport(file, payload);
        }
    }

    private void importCopy(Uri file) {
        importingOrExporting = true;
        IO.execute(() -> {
            String status;
            boolean imported = false;
            try {
                ItineraryExchange.Trip trip;
                try (InputStream input = getContentResolver().openInputStream(file)) {
                    trip = ItineraryExchange.read(input);
                }
                try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                    store.importCopy(trip);
                }
                status = "已导入为新的本机行程，原有记录未更改。";
                imported = true;
            } catch (ItineraryExchange.BadFile bad) {
                if (bad.problem == ItineraryExchange.Problem.VERSION)
                    status = "此文件有不支持的格式版本或多日数据，未导入。";
                else if (bad.problem == ItineraryExchange.Problem.TOO_LARGE)
                    status = "文件超过 96 KB，未导入。";
                else status = "文件不是有效的单日行程，未导入。";
            } catch (IOException | RuntimeException failed) {
                status = "无法读取或保存该文件，未导入。";
            }
            finishTransfer(status, imported);
        });
    }

    private void writeExport(Uri file, byte[] payload) {
        importingOrExporting = true;
        IO.execute(() -> {
            String status;
            try (OutputStream out = getContentResolver().openOutputStream(file, "wt")) {
                if (out == null) throw new IOException("Destination unavailable");
                out.write(payload);
                status = "整份行程已导出。";
            } catch (IOException | RuntimeException failed) {
                status = "导出未完成，目标文件可能不完整。";
            }
            finishTransfer(status, false);
        });
    }

    private void finishTransfer(String status, boolean reload) {
        runOnUiThread(() -> {
            if (!active()) return;
            importingOrExporting = false;
            notifyUser(status);
            if (reload) refresh();
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (pendingExport != null) state.putByteArray(PENDING_EXPORT, pendingExport);
        super.onSaveInstanceState(state);
    }

    private boolean active() { return !isFinishing() && !isDestroyed(); }
    private void notifyUser(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
