package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.ui.TravelUi;

import java.util.List;
import java.util.Set;
import java.util.Collections;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ItineraryHistoryActivity extends Activity {
    public static final String LEGACY_ACCOUNT = "legacy_account";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout list;
    private Set<Long> scheduled = Collections.emptySet();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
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
        io.execute(() -> {
            List<DeviceItineraryStore.Entry> values = null;
            Set<Long> layouts = Collections.emptySet();
            String message = "暂时无法读取本机行程。";
            try {
                if (getIntent().getBooleanExtra(LEGACY_ACCOUNT, false)) {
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
                if (!scheduled.contains(item.id)) {
                    card.addView(edit);
                    card.setOnClickListener(v -> edit.performClick());
                } else card.setOnClickListener(v -> days.performClick());
                card.addView(days);
            } else {
                card.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(item.title)
                    .setMessage((item.demo ? "本地示例\n\n" : "") + item.snapshot
                        + (item.preferences.isEmpty() ? "" : "\n\n偏好：" + item.preferences))
                    .setPositiveButton("关闭", null).show());
            }
            add(card, 12);
        }
    }

    private void add(View view, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(gap);
        list.addView(view, p);
    }

    @Override protected void onDestroy() { io.shutdownNow(); super.onDestroy(); }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
