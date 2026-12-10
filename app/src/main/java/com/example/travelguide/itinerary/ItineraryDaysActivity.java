package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.ui.TravelUi;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Day placement only. The original stops and schedule stay untouched. */
public final class ItineraryDaysActivity extends Activity {
    private static final String TRIP = "day_trip";
    private static final String BEFORE = "previous_days", DRAFT = "draft_days", ROUTE = "previous_route";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private long id;
    private ItineraryDayStore.State original;
    private ItineraryDays draft;
    private boolean busy;
    private TextView status;
    private LinearLayout content;
    private Button save;

    static Intent open(Activity host, long id) {
        return new Intent(host, ItineraryDaysActivity.class).putExtra(TRIP, id);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getLongExtra(TRIP, 0);
        if (id <= 0) { finish(); return; }
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        root.setPadding(dp(16), dp(10), dp(16), dp(10));
        root.addView(TravelUi.text(this, "分天安排", 25, TravelUi.INK, true));
        root.addView(TravelUi.text(this, "只调整站点归属，不重算时间，也不规划跨天路线。", 14, TravelUi.SECONDARY, false));
        status = TravelUi.text(this, "正在读取行程…", 14, TravelUi.SECONDARY, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(status);
        ScrollView scroll = new ScrollView(this);
        content = TravelUi.column(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        save = button("保存安排", v -> persist());
        save.setEnabled(false);
        root.addView(save);
        setContentView(root);
        load(state);
    }

    private void load(Bundle restored) {
        IO.execute(() -> {
            ItineraryDayStore.State found = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                found = ItineraryDayStore.load(store, id);
            } catch (RuntimeException ignored) { }
            ItineraryDayStore.State state = found;
            runOnUiThread(() -> {
                if (!active()) return;
                if (state == null) { status.setText("这条记录目前无法分天；仍可查看原始历史。"); return; }
                original = state;
                draft = state.days;
                if (restored != null && Objects.equals(state.stored, restored.getString(BEFORE))
                        && state.entry.routeJson.equals(restored.getString(ROUTE))) {
                    ItineraryDays recovered = ItineraryDays.parse(restored.getString(DRAFT), state.entry.route);
                    if (recovered != null && recovered.keepsVisited(state.days, state.visited)) draft = recovered;
                }
                render();
            });
        });
    }

    private void render() {
        save.setEnabled(dirty() && !busy);
        status.setText(dirty() ? "有未保存的安排。" : "每个已保存的站点只属于一天。");
        content.removeAllViews();
        for (int i = 0; i < draft.days.size(); i++) {
            int index = i;
            ItineraryDays.Day day = draft.days.get(i);
            TextView title = TravelUi.text(this, day.name + (day.date == null ? "" : " · " + day.date),
                18, TravelUi.INK, true);
            title.setPadding(0, dp(12), 0, 0);
            content.addView(title);
            content.addView(control("编辑名称和日期", v -> editDay(index)));
            if (day.stopIds.isEmpty()) {
                content.addView(TravelUi.text(this, "这一天还没有站点。", 14, TravelUi.SECONDARY, false));
                if (draft.days.size() > 1) content.addView(control("移除空日程", v ->
                    change(draft.removeEmpty(index, original.entry.route))));
            }
            for (ItineraryRoute.Stop stop : original.entry.route.stops()) {
                if (!day.stopIds.contains(stop.id)) continue;
                boolean visited = original.visited.contains(stop.id);
                content.addView(TravelUi.text(this, stop.name + (visited ? " · 已到访" : ""),
                    16, TravelUi.INK, false));
                if (!visited && draft.days.size() > 1) {
                    Button move = control("移动到另一天", v -> chooseDay(stop, index));
                    move.setContentDescription("移动 " + stop.name + " 到另一天");
                    content.addView(move);
                }
            }
        }
        if (draft.days.size() < ItineraryDays.MAX_DAYS) content.addView(control("新建一天", v -> editDay(-1)));
        ItineraryDays single = ItineraryDays.initial(original.entry.route);
        if (!draft.json().equals(single.json()) && single.keepsVisited(original.days, original.visited)) {
            content.addView(control("恢复原始单日安排", v -> new AlertDialog.Builder(this)
                .setTitle("恢复原始单日安排？").setMessage("保存后清除此行程的分天设置，不改变原始安排。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (dialog, which) -> change(single)).show()));
        }
        content.addView(button("查看原始安排", v -> new AlertDialog.Builder(this)
            .setTitle("原始安排 · 非分天时间表")
            .setMessage(original.entry.snapshot + (original.entry.preferences.isEmpty() ? ""
                : "\n\n偏好：" + original.entry.preferences)).setPositiveButton("关闭", null).show()));
    }

    private void editDay(int index) {
        ItineraryDays.Day old = index < 0 ? null : draft.days.get(index);
        boolean frozen = old != null && old.stopIds.stream().anyMatch(original.visited::contains);
        LinearLayout editor = TravelUi.column(this);
        editor.setPadding(dp(18), 0, dp(18), 0);
        EditText name = new EditText(this);
        name.setSingleLine();
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(ItineraryDays.MAX_NAME)});
        name.setHint("日程名称");
        name.setText(old == null ? "第 " + (draft.days.size() + 1) + " 天" : old.name);
        editor.addView(name);
        LocalDate[] date = {old == null ? null : old.date};
        Button choose = button(date[0] == null ? "选择日期（可选）" : date[0].toString(), null);
        choose.setEnabled(!frozen);
        choose.setOnClickListener(v -> {
            LocalDate current = date[0];
            if (current == null) {
                // Suggest the next following date; nothing is saved until the dialog is confirmed.
                for (ItineraryDays.Day day : draft.days) if (day.date != null) current = day.date.plusDays(1);
                if (current == null) current = LocalDate.now();
            }
            new DatePickerDialog(this, (picker, year, month, day) -> {
                date[0] = LocalDate.of(year, month + 1, day);
                choose.setText(date[0].toString());
            }, current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth()).show();
        });
        editor.addView(choose);
        Button clear = button("清除日期", v -> { date[0] = null; choose.setText("选择日期（可选）"); });
        clear.setEnabled(!frozen);
        editor.addView(clear);
        TextView error = TravelUi.text(this, frozen ? "已有已到访站点，日期不能修改。" : "",
            14, TravelUi.SECONDARY, false);
        editor.addView(error);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(old == null ? "新建一天" : "编辑日程")
            .setView(editor).setPositiveButton("确定", null).setNegativeButton("取消", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String title = name.getText().toString();
                ItineraryRoute route = original.entry.route;
                ItineraryDays next = index < 0 ? draft.add(title, date[0], route) : draft.rename(index, title, date[0], route);
                if (change(next)) dialog.dismiss();
                else error.setText("不能更改已到访站点所属的日期。");
            } catch (IllegalArgumentException invalid) {
                error.setText("请填写名称，日期按天先后排且不能重复（1900–2200 年）。");
            }
        });
    }

    private void chooseDay(ItineraryRoute.Stop stop, int source) {
        List<String> labels = new ArrayList<>();
        List<Integer> targets = new ArrayList<>();
        for (int i = 0; i < draft.days.size(); i++) if (i != source) {
            ItineraryDays.Day target = draft.days.get(i);
            labels.add((i + 1) + ". " + target.name + (target.date == null ? "" : " · " + target.date));
            targets.add(i);
        }
        new AlertDialog.Builder(this).setTitle("移动 " + stop.name)
            .setItems(labels.toArray(new String[0]), (dialog, which) ->
                change(draft.move(stop.id, targets.get(which), original.entry.route)))
            .setNegativeButton("取消", null).show();
    }

    private boolean change(ItineraryDays next) {
        if (busy || !next.keepsVisited(original.days, original.visited)) {
            status.setText("不能移动已到访的站点，也不能改它所属的日期。");
            return false;
        }
        draft = next;
        render();
        return true;
    }

    private void persist() {
        if (busy || !dirty()) return;
        busy = true;
        render();
        ItineraryDays next = draft;
        ItineraryDayStore.State before = original;
        IO.execute(() -> {
            ItineraryDayStore.Result outcome = ItineraryDayStore.Result.UNAVAILABLE;
            ItineraryDayStore.State saved = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                outcome = ItineraryDayStore.save(store, before, next);
                if (outcome == ItineraryDayStore.Result.SAVED) saved = ItineraryDayStore.load(store, id);
            } catch (RuntimeException ignored) { }
            ItineraryDayStore.Result result = outcome;
            ItineraryDayStore.State reloaded = saved;
            runOnUiThread(() -> {
                if (!active()) return;
                busy = false;
                if (reloaded != null) { original = reloaded; draft = reloaded.days; }
                render();
                status.setText(reloaded != null ? "已保存到本机。"
                    : result == ItineraryDayStore.Result.VISITED ? "有站点刚标记为到访，不能保存本次移动。"
                    : result == ItineraryDayStore.Result.CHANGED ? "行程已更新。请回到历史行程重新打开。"
                    : "暂时无法保存，未丢弃当前编辑。");
            });
        });
    }

    @Override public void onBackPressed() {
        if (busy) return;
        if (!dirty()) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setTitle("放弃未保存的分天安排？")
            .setNegativeButton("继续编辑", null).setPositiveButton("放弃修改", (d, w) -> finish()).show();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        if (dirty()) {
            out.putString(BEFORE, original.stored);
            out.putString(ROUTE, original.entry.routeJson);
            out.putString(DRAFT, draft.json());
        }
        super.onSaveInstanceState(out);
    }

    private boolean dirty() { return draft != null && !draft.json().equals(original.days.json()); }
    private boolean active() { return !isFinishing() && !isDestroyed(); }
    private Button control(String label, View.OnClickListener listener) {
        Button button = button(label, listener);
        button.setEnabled(!busy);
        return button;
    }
    private Button button(String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        TravelUi.soften(this, button, TravelUi.PALE_BLUE, TravelUi.BLUE, 12);
        button.setOnClickListener(listener);
        return button;
    }
    private int dp(int value) { return TravelUi.dp(this, value); }
}
