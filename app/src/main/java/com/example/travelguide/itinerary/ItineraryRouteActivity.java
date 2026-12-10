package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.places.SavedPlaceLinks;
import com.example.travelguide.ui.TravelUi;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Edit the coordinate snapshots, not the planner's original text or duration estimates. */
public final class ItineraryRouteActivity extends Activity {
    private static final String ID = "route_itinerary_id";
    private static final String ORIGINAL = "route_before_edit";
    private static final String DRAFT = "route_unsaved_edit";
    static final String REVISION = "map_draft_revision";
    private String revision;
    private ItineraryRoute originalDraft;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout rows;
    private TextView status, progressStatus;
    private Button save, showOriginal, nextStop;
    private ItineraryRouteMap map;
    private ItineraryEstimatePanel estimate;
    private DeviceItineraryStore.Entry entry;
    private ItineraryRoute route;
    private Set<String> visited;
    private long id;
    private boolean saving;

    static Intent open(Activity host, long id) {
        return new Intent(host, ItineraryRouteActivity.class).putExtra(ID, id);
    }

    static Intent editDraft(Activity host, ItineraryRoute draft, String revision) {
        return new Intent(host, ItineraryRouteActivity.class)
            .putExtra(DRAFT, draft.toJson()).putExtra(REVISION, revision);
    }

    static ItineraryRoute readDraftResult(Intent result, String expectedRevision) {
        if (result == null || expectedRevision == null
                || !expectedRevision.equals(result.getStringExtra(REVISION))) return null;
        return ItineraryRoute.parse(result.getStringExtra(DRAFT));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getLongExtra(ID, 0);
        if (id <= 0) {
            revision = getIntent().getStringExtra(REVISION);
            originalDraft = ItineraryRoute.parse(getIntent().getStringExtra(DRAFT));
            if (!OvsaClient.text(revision, 128) || originalDraft == null) { finish(); return; }
        }
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(16), dp(12), dp(16), dp(16));
        body.addView(TravelUi.text(this, originalDraft == null ? "地图行程" : "地图草案", 25, TravelUi.INK, true));
        map = new ItineraryRouteMap(this);
        map.addTo(body);
        estimate = new ItineraryEstimatePanel(this, body, map);
        status = TravelUi.text(this, "正在读取本机行程…", 14, TravelUi.SECONDARY, false);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        progressStatus = TravelUi.text(this, "", 14, TravelUi.SECONDARY, false);
        progressStatus.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        progressStatus.setVisibility(android.view.View.GONE);
        body.addView(progressStatus);
        nextStop = button("规划去下一站", v -> {
            if (saving || dirty() || visited == null) return;
            ItineraryRoute.Stop next = new ItineraryVisitProgress(entry.route, visited).next;
            if (next != null) chooseDirections(next);
        });
        nextStop.setVisibility(android.view.View.GONE);
        body.addView(nextStop);
        rows = TravelUi.column(this);
        body.addView(rows);
        showOriginal = button("查看原始安排", v -> showOriginal());
        showOriginal.setVisibility(originalDraft == null ? android.view.View.VISIBLE : android.view.View.GONE);
        showOriginal.setEnabled(false);
        body.addView(showOriginal);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        save = button(originalDraft == null ? "保存顺序和地点" : "应用修改", v -> save());
        save.setEnabled(false);
        root.addView(save);
        setContentView(root);

        if (originalDraft == null) load(state);
        else {
            ItineraryRoute edited = state == null ? null : ItineraryRoute.parse(state.getString(DRAFT));
            route = edited == null ? originalDraft : edited;
            render();
        }
    }

    private void load(Bundle state) {
        io.execute(() -> {
            DeviceItineraryStore.Entry found = null;
            Set<String> read = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                found = store.get(id);
                if (found != null && found.route != null) read = store.visits(id);
            } catch (RuntimeException ignored) { /* Do not present unknown progress as empty. */ }
            DeviceItineraryStore.Entry result = found;
            Set<String> progress = read;
            runOnUiThread(() -> {
                if (!active()) return;
                if (result == null || result.route == null) {
                    map.setVisibility(android.view.View.GONE);
                    status.setText("没有可编辑的坐标。原始行程仍可在历史页查看。");
                    return;
                }
                entry = result;
                route = result.route;
                visited = progress;
                if (state != null && entry.routeJson.equals(state.getString(ORIGINAL))) {
                    ItineraryRoute draft = ItineraryRoute.parse(state.getString(DRAFT));
                    if (draft != null) route = draft;
                }
                showOriginal.setEnabled(true);
                render();
            });
        });
    }

    private void render() {
        boolean dirty = dirty();
        status.setText(originalDraft != null ? "未保存。可调整顺序，或从本机收藏替换一站。"
            : dirty || entry.routeEdited ? "原始安排时间不会随手动编辑更新。" : "可调整顺序或从本机收藏替换一站。");
        save.setEnabled(dirty && !saving);
        ItineraryVisitProgress progress = visited == null ? null : new ItineraryVisitProgress(entry.route, visited);
        if (originalDraft == null) renderProgress(progress, dirty);
        rows.removeAllViews();
        for (int i = 0; i < route.stops().size(); i++) {
            int index = i;
            ItineraryRoute.Stop stop = route.stops().get(i);
            LinearLayout item = TravelUi.column(this);
            item.setPadding(0, dp(10), 0, 0);
            LinearLayout heading = new LinearLayout(this);
            boolean marked = progress != null && progress.hasVisited(stop.id);
            heading.addView(TravelUi.text(this, (i + 1) + ". " + stop.name + (marked && !dirty ? " · 已到访" : ""),
                16, TravelUi.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
            if (progress != null && !dirty) {
                Button visit = button(marked ? "撤销到访" : "标记到访", v -> markVisit(stop, !marked));
                visit.setContentDescription((marked ? "撤销到访 " : "标记到访 ") + stop.name);
                visit.setEnabled(!saving);
                heading.addView(visit);
            }
            item.addView(heading);
            LinearLayout controls = new LinearLayout(this);
            Button up = button("上移", v -> change(route.move(index, index - 1)));
            up.setContentDescription("上移 " + stop.name);
            up.setEnabled(!saving && index > 0);
            Button down = button("下移", v -> change(route.move(index, index + 1)));
            down.setContentDescription("下移 " + stop.name);
            down.setEnabled(!saving && index < route.stops().size() - 1);
            Button replace = button("替换", v -> pickReplacement(index));
            replace.setContentDescription("替换 " + stop.name);
            replace.setEnabled(!saving);
            Button directions = button("路线", v -> chooseDirections(stop));
            directions.setContentDescription("用高德规划到 " + stop.name + " 的路线");
            directions.setEnabled(!saving);
            Button[] actions = originalDraft == null
                ? new Button[]{up, down, replace, directions} : new Button[]{up, down, replace};
            for (Button control : actions) {
                controls.addView(control, new LinearLayout.LayoutParams(0, -2, 1));
            }
            item.addView(controls);
            rows.addView(item);
        }
        map.show(route);
        estimate.show(route, !saving);
    }

    private void renderProgress(ItineraryVisitProgress progress, boolean dirty) {
        progressStatus.setVisibility(android.view.View.VISIBLE);
        nextStop.setVisibility(!dirty && progress != null && progress.next != null
            ? android.view.View.VISIBLE : android.view.View.GONE);
        nextStop.setEnabled(!saving);
        if (dirty) progressStatus.setText("保存站点改动后可继续记录到访。");
        else if (progress == null) progressStatus.setText("暂时无法读取到访进度，请从历史行程重新打开。");
        else {
            String count = "到访进度 " + progress.visited + "/" + entry.route.stops().size();
            progressStatus.setText(count + (progress.next == null
                ? " · 全部到访" : " · 下一站：" + progress.next.name));
        }
    }

    private void markVisit(ItineraryRoute.Stop stop, boolean mark) {
        if (saving || dirty() || visited == null) return;
        saving = true;
        String expected = entry.routeJson;
        render();
        io.execute(() -> {
            Set<String> persisted = null;
            boolean failed = false;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                persisted = store.setVisited(id, expected, stop.id, mark);
            } catch (RuntimeException ignored) { failed = true; }
            Set<String> result = persisted;
            boolean storageFailed = failed;
            runOnUiThread(() -> {
                if (!active()) return;
                saving = false;
                if (!storageFailed) visited = result; // null also disables controls after a stale-route rejection.
                render();
                if (storageFailed) progressStatus.setText("未能保存到访进度，请重试。");
                else if (result == null) progressStatus.setText("行程已变更，请从历史行程重新打开。");
            });
        });
    }

    private void chooseDirections(ItineraryRoute.Stop stop) {
        AmapRouteHandoff.Mode[] modes = AmapRouteHandoff.Mode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = modes[i].label;
        new AlertDialog.Builder(this).setTitle("用高德规划路线")
            .setItems(labels, (dialog, picked) -> openDirections(stop, modes[picked]))
            .setNegativeButton("取消", null).show();
    }

    private void openDirections(ItineraryRoute.Stop stop, AmapRouteHandoff.Mode mode) {
        AmapRouteHandoff.Links links = AmapRouteHandoff.links(stop.longitude, stop.latitude, stop.name, mode);
        if (links == null || openAmapLink(links.nativeUri, AmapRouteHandoff.AMAP_PACKAGE)) return;
        new AlertDialog.Builder(this).setTitle("无法打开高德地图 App")
            .setMessage("可以用网页版高德规划到这站的路线。")
            .setNegativeButton("取消", null)
            .setPositiveButton("打开网页版", (dialog, which) -> {
                if (!openAmapLink(links.webUri, null)) {
                    new AlertDialog.Builder(this).setTitle("无法打开网页路线")
                        .setMessage("请安装能打开网页的浏览器，或直接安装高德地图。")
                        .setPositiveButton("知道了", null).show();
                }
            }).show();
    }

    private boolean openAmapLink(String link, String targetPackage) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        if (targetPackage != null) intent.setPackage(targetPackage).addCategory(Intent.CATEGORY_DEFAULT);
        try {
            // Direct launch avoids the package visibility restrictions of Android 11 query APIs.
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private boolean dirty() {
        String before = originalDraft != null ? originalDraft.toJson() : entry == null ? null : entry.routeJson;
        return route != null && before != null && !before.equals(route.toJson());
    }

    private void change(ItineraryRoute next) {
        if (saving) return;
        route = next;
        render();
    }

    private void pickReplacement(int index) {
        if (saving || route == null) return;
        ItineraryRoute before = route;
        io.execute(() -> {
            List<ItineraryRoute.Stop> choices = new ArrayList<>();
            boolean failed = false;
            try {
                for (ItineraryRoute.Stop candidate : SavedPlaceLinks.forItinerary(this)) {
                    boolean present = false;
                    for (ItineraryRoute.Stop stop : before.stops()) {
                        if (stop.id.equals(candidate.id)) { present = true; break; }
                    }
                    if (!present) choices.add(candidate);
                }
            } catch (Exception ignored) { failed = true; }
            boolean readFailed = failed;
            runOnUiThread(() -> {
                if (!active() || saving || route != before) return;
                if (choices.isEmpty()) {
                    status.setText(readFailed ? "暂时无法读取本机收藏。" : "先收藏一个不在此行程中的真实地图地点。");
                    return;
                }
                String[] names = new String[choices.size()];
                for (int i = 0; i < choices.size(); i++) names[i] = choices.get(i).name;
                new AlertDialog.Builder(this).setTitle("从本机收藏替换")
                    .setItems(names, (dialog, picked) -> {
                        if (!saving && route == before) change(before.replace(index, choices.get(picked)));
                    }).setNegativeButton("取消", null).show();
            });
        });
    }

    private void save() {
        if (saving || !dirty()) return;
        if (originalDraft != null) {
            setResult(RESULT_OK, new Intent().putExtra(DRAFT, route.toJson()).putExtra(REVISION, revision));
            finish();
            return;
        }
        saving = true;
        ItineraryRoute proposed = route;
        DeviceItineraryStore.Entry before = entry;
        String expected = entry.routeJson;
        render();
        io.execute(() -> {
            boolean committed = false;
            DeviceItineraryStore.Entry updated = null;
            Set<String> persisted = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                committed = store.updateRoute(id, expected, proposed);
                if (committed) {
                    // The route is already saved; a failed read-back must not be
                    // reported as a failed save, or a retry would CAS against the
                    // stale routeJson and could never succeed. Fall back to the
                    // proposed route locally and leave visited null (the existing
                    // "暂时无法读取到访进度" degradation) instead.
                    try {
                        updated = store.get(id);
                        if (updated != null && updated.route == null) updated = null;
                    } catch (RuntimeException ignored) { updated = null; }
                    if (updated != null) {
                        try {
                            persisted = store.visits(id);
                        } catch (RuntimeException ignored) { persisted = null; }
                    }
                }
            } catch (RuntimeException ignored) { /* Keep the unsaved draft available. */ }
            boolean saved = committed;
            DeviceItineraryStore.Entry result = updated;
            Set<String> progress = persisted;
            runOnUiThread(() -> {
                if (!active()) return;
                saving = false;
                if (saved) {
                    entry = result != null ? result : before.withSavedRoute(proposed);
                    route = entry.route;
                    visited = progress;
                    render();
                    status.setText("已保存。原始安排时间不会随手动编辑更新。");
                } else {
                    render();
                    status.setText("未能保存。请重试，或从历史行程重新打开。");
                }
            });
        });
    }

    private void showOriginal() {
        if (entry == null) return;
        new AlertDialog.Builder(this).setTitle("原始安排 · 不随手动编辑更新")
            .setMessage(entry.snapshot + (entry.preferences.isEmpty() ? "" : "\n\n偏好：" + entry.preferences))
            .setPositiveButton("关闭", null).show();
    }

    @Override public void onBackPressed() {
        if (saving) return;
        if (!dirty()) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setTitle("离开并放弃未保存的修改？")
            .setNegativeButton("继续编辑", null).setPositiveButton("放弃修改", (d, w) -> finish()).show();
    }

    @Override protected void onResume() { super.onResume(); if (map != null) map.resume(); }
    @Override protected void onPause() { if (map != null) map.pause(); super.onPause(); }
    @Override protected void onStop() {
        if (estimate != null) estimate.invalidate();
        super.onStop();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        if (dirty()) {
            if (entry != null) state.putString(ORIGINAL, entry.routeJson);
            state.putString(DRAFT, route.toJson());
        }
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        if (map != null) map.destroy();
        // Let already accepted SQLite writes finish; no new work is submitted after destruction.
        io.shutdown();
        super.onDestroy();
    }
    private boolean active() { return !isFinishing() && !isDestroyed(); }
    private int dp(int n) { return TravelUi.dp(this, n); }
    private Button button(String title, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(title);
        TravelUi.soften(this, button, TravelUi.PALE_BLUE, TravelUi.BLUE, 12);
        button.setOnClickListener(listener);
        return button;
    }
}
