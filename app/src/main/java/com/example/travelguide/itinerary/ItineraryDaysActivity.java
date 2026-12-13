package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.ui.TravelUi;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Day placement only. The original stops and schedule stay untouched. */
public final class ItineraryDaysActivity extends Activity {
    private static final String TRIP = "day_trip";
    private static final String BEFORE = "previous_days", DRAFT = "draft_days", ROUTE = "previous_route";
    private static final String DRAFT_ORIGINS = "draft_day_origins";
    private static final String EDIT = "day_edit_draft";
    private static final String PICKER_DATE = "day_edit_picker_date";
    private static final String STATE_SELECTED_DAY = "selected_day";
    private static final String RESTORE_SINGLE = "restore_single";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private long id;
    private ItineraryDayStore.State original;
    private ItineraryDays draft;
    private boolean busy;
    private int selectedDay;
    private TextView status;
    private LinearLayout chips, content;
    private Button save;
    // Unconfirmed edit-day dialog input (#357), mirrored into the
    // saved state so recreation reopens the same form; cleared only
    // by confirm or explicit cancel, never applied implicitly.
    private ItineraryDays.DayEditDraft pendingEdit;
    // The inner calendar while it is showing (#452): its tentative
    // selection is read into saved state on recreation, so the
    // picker reopens where the user left it instead of dropping
    // back to the outer form's old date.
    private DatePickerDialog openDatePicker;
    private boolean chipsEntered;
    // Saved state kept for an in-page retry after a transient read
    // failure (#476), so the retry recovers the same draft/edit form
    // the first load would have; cleared once a load succeeds.
    private Bundle pendingRestore;
    private boolean loading;
    private int enteredDay = -1;
    // Outcome of an accepted save, retained across recreation
    // (#496): rotation during the write must not drop its result.
    // The restored page attaches here, stays busy while the save
    // settles, then shows the result with the draft retained.
    private static final ItineraryDaysSaveMailbox SAVE_MAILBOX =
        new ItineraryDaysSaveMailbox();
    private final ItineraryDaysSaveMailbox.Listener saveListener =
        this::handleSaveOutcome;
    private String saveNotice;
    // The current draft came from 恢复原始单日安排 (#832): the write
    // transaction must recheck that one-jump merge against the
    // visited marks it reads, not the ones this page loaded. Any
    // manual edit clears it; recreation carries it with the draft.
    private boolean restoreSingle;

    static Intent open(Activity host, long id) {
        return new Intent(host, ItineraryDaysActivity.class).putExtra(TRIP, id);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getLongExtra(TRIP, 0);
        if (id <= 0) { finish(); return; }
        // The viewed day survives recreation (#335); render() clamps it
        // to the restored layout, landing on a neighbour if that day is
        // gone. Restoring it changes no stops, dates, or visited marks.
        if (state != null) selectedDay = state.getInt(STATE_SELECTED_DAY, 0);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout header = TravelUi.column(this);
        header.setPadding(dp(20), dp(14), dp(20), 0);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        titleRow.addView(TravelUi.backButton(this, false, this::onBackPressed));
        titleRow.addView(TravelUi.heading(this, "分天安排", 28),
            new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(titleRow);
        LinearLayout.LayoutParams subtitleSpace = new LinearLayout.LayoutParams(-1, -2);
        subtitleSpace.topMargin = dp(6);
        header.addView(TravelUi.text(this, "只调整站点归属，不重算时间，也不规划跨天路线。",
            13, TravelUi.SECONDARY, false), subtitleSpace);
        status = TravelUi.text(this, "正在读取行程…", 13, TravelUi.BLUE, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams statusSpace = new LinearLayout.LayoutParams(-1, -2);
        statusSpace.topMargin = dp(8);
        header.addView(status, statusSpace);
        root.addView(header);
        TravelUi.enterStagger(header);
        // Day chips: horizontal switcher above the selected day's cards.
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setClipToPadding(false);
        chipScroll.setPadding(dp(20), dp(14), dp(20), dp(4));
        chips = new LinearLayout(this);
        chipScroll.addView(chips);
        root.addView(chipScroll);
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        content = TravelUi.column(this);
        content.setPadding(dp(20), dp(10), dp(20), dp(18));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        // Glass save bar floating over the page gradient.
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(dp(8), dp(8), dp(8), dp(8));
        save = button("保存安排", v -> persist());
        save.setEnabled(false);
        TravelUi.soften(this, save, TravelUi.BLUE, TravelUi.WHITE, 16);
        actions.addView(save, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams actionsSpace = new LinearLayout.LayoutParams(-1, -2);
        actionsSpace.setMargins(dp(16), dp(4), dp(16), dp(10));
        View actionsWrap = TravelUi.glassWrap(this, null, actions, 26);
        root.addView(actionsWrap, actionsSpace);
        setContentView(root);
        TravelUi.reveal(actionsWrap, 3 * TravelUi.STAGGER_STEP_MS);
        // Register for any save outcome held from the destroyed
        // page (#496). This page has not read the trip back yet,
        // so handleSaveOutcome refuses it for now and the mailbox
        // keeps holding it -- across another rotation too (#664) --
        // until the load below lands and re-attaches.
        SAVE_MAILBOX.attach(saveListener);
        load(state);
    }

    private void load(Bundle restored) {
        if (loading) return;
        loading = true;
        pendingRestore = restored;
        status.setText("正在读取行程…");
        IO.execute(() -> {
            ItineraryDayStore.State found = null;
            boolean threw = false;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                found = ItineraryDayStore.load(store, id);
            } catch (RuntimeException failed) { threw = true; }
            ItineraryDayStore.State state = found;
            ItineraryDaysLoad.Outcome outcome =
                ItineraryDaysLoad.classify(threw, state != null);
            runOnUiThread(() -> {
                loading = false;
                if (!active()) return;
                if (outcome == ItineraryDaysLoad.Outcome.TRANSIENT_FAILURE) {
                    showLoadRetry();
                    // A settled save's result (#496) is told even on
                    // the failure page; peeked, not consumed, so it
                    // stays held for the retry's successful load to
                    // apply, and survives another rotation (#664).
                    ItineraryDaysSaveMailbox.Outcome pending =
                        SAVE_MAILBOX.peek(id);
                    if (pending != null)
                        status.setText(pending.message
                            + "读取行程时出错，可在本页重试。");
                    return;
                }
                if (state == null) {
                    ItineraryDaysSaveMailbox.Outcome pending =
                        SAVE_MAILBOX.peek(id);
                    status.setText((pending != null ? pending.message : "")
                        + "这条记录目前无法分天；仍可查看原始历史。");
                    return;
                }
                pendingRestore = null;
                original = state;
                draft = state.days.beginEdit(state.entry.route);
                boolean identity = restored != null
                    && Objects.equals(state.stored, restored.getString(BEFORE))
                    && state.entry.routeJson.equals(restored.getString(ROUTE));
                boolean draftRecovered = restored == null
                    || restored.getString(DRAFT) == null;
                if (identity) {
                    ItineraryDays recovered = ItineraryDays.parse(restored.getString(DRAFT), state.entry.route);
                    if (recovered != null) {
                        recovered = recovered.withEditOrigins(state.entry.route,
                            restored.getIntArray(DRAFT_ORIGINS), state.days.days.size());
                        if (recovered.keepsEditedVisited(state.days, state.visited)) {
                            draft = recovered;
                            draftRecovered = true;
                            restoreSingle = restored.getBoolean(RESTORE_SINGLE);
                        }
                    }
                }
                // Reopen the unconfirmed edit form exactly as left
                // (#357), only against the same record and the draft
                // it was editing; nothing is applied until confirm.
                ItineraryDays.DayEditDraft edit = identity && draftRecovered
                    ? ItineraryDays.DayEditDraft.decode(restored.getString(EDIT)) : null;
                if (edit != null && edit.index >= draft.days.size()) edit = null;
                if (edit != null && edit.index >= 0) selectedDay = edit.index;
                // The inner calendar was still open at recreation
                // (#452): reopen it on the tentative selection. It
                // is not applied to the form until its confirm.
                LocalDate pickerDate = null;
                if (edit != null && restored.containsKey(PICKER_DATE)) {
                    try {
                        LocalDate tentative =
                            LocalDate.ofEpochDay(restored.getLong(PICKER_DATE));
                        if (tentative.getYear() >= 1900
                                && tentative.getYear() <= 2200)
                            pickerDate = tentative;
                    } catch (RuntimeException corrupt) { /* reopen form only */ }
                }
                // A save accepted by the destroyed page may still be
                // settling (#496): stay busy so this page cannot
                // edit or write again until its outcome lands here.
                if (SAVE_MAILBOX.inFlight(id)) busy = true;
                render();
                if (edit != null) editDay(edit.index, edit, pickerDate);
                // Read-back landed: take any save outcome the
                // mailbox held while this page (or a destroyed
                // predecessor) could not show it yet (#496, #664).
                // Delivered exactly once here; nothing re-writes.
                SAVE_MAILBOX.attach(saveListener);
            });
        });
    }

    /**
     * Transient read failure (#476): say so plainly and offer an
     * in-page retry of the same itinerary, instead of the
     * unplannable message with no way back but leaving the page.
     * The retry re-runs load() with the same saved state, so a
     * recovered draft/edit form is restored exactly as the first
     * load would have; success renders the original arrangement.
     */
    private void showLoadRetry() {
        status.setText("读取行程时出错，可能是临时故障；原安排没有被改动。");
        chips.removeAllViews();
        content.removeAllViews();
        LinearLayout card = TravelUi.card(this);
        card.addView(TravelUi.text(this,
            "暂时读不到这条行程的分天安排。数据库恢复后，可在本页重试同一份行程。",
            15, TravelUi.SECONDARY, false));
        Button retry = button("重试读取", v -> load(pendingRestore));
        LinearLayout.LayoutParams retrySpace = new LinearLayout.LayoutParams(-1, -2);
        retrySpace.topMargin = dp(12);
        card.addView(retry, retrySpace);
        addCard(card);
    }

    private void render() {
        save.setEnabled(dirty() && !busy);
        // A settled save's result (#496) outranks the generic draft
        // hint until the user edits again: a failed save must keep
        // saying it did not land, with the draft and its save
        // button (the retry entry) still here.
        status.setText(saveNotice != null ? saveNotice
            : dirty() ? "有未保存的安排。" : "每个已保存的站点只属于一天。");
        selectedDay = Math.max(0, Math.min(selectedDay, draft.days.size() - 1));
        chips.removeAllViews();
        for (int i = 0; i < draft.days.size(); i++) {
            int index = i;
            Button chip = new Button(this);
            chip.setText(draft.days.get(i).name);
            chip.setTextSize(14);
            boolean selected = index == selectedDay;
            TravelUi.soften(this, chip, selected ? TravelUi.BLUE : 0x99ffffff,
                selected ? TravelUi.WHITE : TravelUi.INK, 16);
            chip.setEnabled(!busy);
            chip.setOnClickListener(v -> { selectedDay = index; render(); });
            LinearLayout.LayoutParams chipSpace = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) chipSpace.leftMargin = dp(8);
            chips.addView(chip, chipSpace);
        }
        if (draft.days.size() < ItineraryDays.MAX_DAYS) {
            Button add = control("新建一天", v -> editDay(-1));
            add.setTextSize(14);
            LinearLayout.LayoutParams addSpace = new LinearLayout.LayoutParams(-2, -2);
            addSpace.leftMargin = dp(8);
            chips.addView(add, addSpace);
        }

        content.removeAllViews();
        int index = selectedDay;
        ItineraryDays.Day day = draft.days.get(index);
        LinearLayout dayHead = new LinearLayout(this);
        dayHead.setGravity(android.view.Gravity.CENTER_VERTICAL);
        dayHead.addView(TravelUi.text(this,
            day.name + (day.date == null ? "" : " · " + ItineraryDays.dateLabel(day.date)),
            17, TravelUi.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button edit = control("编辑名称和日期", v -> editDay(index));
        edit.setTextSize(13);
        dayHead.addView(edit);
        content.addView(dayHead);
        if (day.stopIds.isEmpty()) {
            LinearLayout empty = TravelUi.card(this);
            empty.addView(TravelUi.text(this, "这一天还没有站点。", 15, TravelUi.SECONDARY, false));
            if (draft.days.size() > 1) {
                Button remove = control("移除空日程", v ->
                    change(draft.removeEmpty(index, original.entry.route)));
                LinearLayout.LayoutParams removeSpace = new LinearLayout.LayoutParams(-1, -2);
                removeSpace.topMargin = dp(12);
                empty.addView(remove, removeSpace);
            }
            addCard(empty);
        }
        int number = 0;
        for (ItineraryRoute.Stop stop : original.entry.route.stops()) {
            if (!day.stopIds.contains(stop.id)) continue;
            number++;
            boolean visited = original.visited.contains(stop.id);
            LinearLayout card = TravelUi.card(this);
            LinearLayout headline = new LinearLayout(this);
            headline.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView node = TravelUi.text(this, visited ? "✓" : String.valueOf(number),
                13, visited ? TravelUi.WHITE : TravelUi.BLUE, true);
            node.setGravity(android.view.Gravity.CENTER);
            node.setBackground(TravelUi.fill(visited ? TravelUi.BLUE : 0x99d9ecec, dp(14)));
            node.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            headline.addView(node, new LinearLayout.LayoutParams(dp(28), dp(28)));
            TextView name = TravelUi.text(this, stop.name + (visited ? " · 已到访" : ""),
                17, TravelUi.INK, true);
            LinearLayout.LayoutParams nameSpace = new LinearLayout.LayoutParams(0, -2, 1);
            nameSpace.leftMargin = dp(12);
            headline.addView(name, nameSpace);
            card.addView(headline);
            if (!visited && draft.days.size() > 1) {
                Button move = control("移动到另一天", v -> chooseDay(stop, index));
                move.setContentDescription("移动 " + stop.name + " 到另一天");
                LinearLayout.LayoutParams moveSpace = new LinearLayout.LayoutParams(-1, -2);
                moveSpace.topMargin = dp(12);
                card.addView(move, moveSpace);
            }
            addCard(card);
        }
        ItineraryDays single = original.days.originalSingleDraft(original.entry.route);
        // Restore is a one-jump merge with no emptying step, so
        // it uses the strict guard (#712), not the draft one.
        if (!draft.json().equals(single.json())
                && single.keepsVisitedOnRestore(original.days, original.visited)) {
            Button restore = control("恢复原始单日安排", v -> new AlertDialog.Builder(this)
                .setTitle("恢复原始单日安排？").setMessage("保存后清除此行程的分天设置，不改变原始安排。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (dialog, which) -> change(single, true)).show());
            LinearLayout.LayoutParams restoreSpace = new LinearLayout.LayoutParams(-1, -2);
            restoreSpace.topMargin = dp(20);
            content.addView(restore, restoreSpace);
        }
        Button originalButton = button("查看原始安排", v -> new AlertDialog.Builder(this)
            .setTitle("原始安排 · 非分天时间表")
            .setMessage(original.entry.snapshot + (original.entry.preferences.isEmpty() ? ""
                : "\n\n偏好：" + original.entry.preferences)).setPositiveButton("关闭", null).show());
        LinearLayout.LayoutParams originalSpace = new LinearLayout.LayoutParams(-1, -2);
        originalSpace.topMargin = dp(12);
        content.addView(originalButton, originalSpace);
        if (!chipsEntered) {
            chipsEntered = true;
            TravelUi.enterStagger(chips);
        }
        // Day switch re-enters the cards; in-day edits (move/remove) do not.
        if (selectedDay != enteredDay) {
            enteredDay = selectedDay;
            TravelUi.enterStagger(content);
        }
    }

    private void addCard(View card) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        content.addView(card, params);
    }

    private void editDay(int index) { editDay(index, null, null); }

    private void editDay(int index, ItineraryDays.DayEditDraft restoredEdit,
                         LocalDate restoredPickerDate) {
        ItineraryDays.Day old = index < 0 ? null : draft.days.get(index);
        boolean frozen = old != null && old.stopIds.stream().anyMatch(original.visited::contains);
        LinearLayout editor = TravelUi.column(this);
        editor.setPadding(dp(18), 0, dp(18), 0);
        EditText name = new EditText(this);
        name.setSingleLine();
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(ItineraryDays.MAX_NAME)});
        name.setHint("日程名称");
        name.setText(restoredEdit != null ? restoredEdit.name
            : old == null ? draft.defaultName() : old.name);
        editor.addView(name);
        LocalDate[] date = {restoredEdit != null ? restoredEdit.date
            : old == null ? null : old.date};
        TextView error = TravelUi.text(this, frozen ? "已有已到访站点，日期不能修改。" : "",
            14, TravelUi.SECONDARY, false);
        pendingEdit = new ItineraryDays.DayEditDraft(
            index, name.getText().toString(), date[0]);
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                pendingEdit = new ItineraryDays.DayEditDraft(index, text.toString(), date[0]);
            }
        });
        Button choose = button(date[0] == null ? "选择日期（可选）" : ItineraryDays.dateLabel(date[0]), null);
        choose.setEnabled(!frozen);
        choose.setOnClickListener(v -> {
            LocalDate current = date[0];
            if (current == null) {
                current = draft.suggestedDate(index < 0 ? draft.days.size() : index, LocalDate.now());
                if (current == null) {
                    error.setText("前后日期之间没有空档，这一天暂时排不进日期；可先调整相邻日的日期。");
                    return;
                }
            }
            showDatePicker(current, index, name, date, choose);
        });
        editor.addView(choose);
        Button clear = button("清除日期", v -> {
            date[0] = null;
            pendingEdit = new ItineraryDays.DayEditDraft(
                index, name.getText().toString(), null);
            choose.setText("选择日期（可选）");
        });
        clear.setEnabled(!frozen);
        editor.addView(clear);
        editor.addView(error);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(old == null ? "新建一天" : "编辑日程")
            .setView(editor).setPositiveButton("确定", null)
            // Explicit cancel discards the form draft (#357);
            // recreation keeps it via the saved state instead.
            .setNegativeButton("取消", (d, which) -> pendingEdit = null).create();
        dialog.setOnCancelListener(d -> pendingEdit = null);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String title = name.getText().toString();
                ItineraryRoute route = original.entry.route;
                ItineraryDays next = index < 0 ? draft.add(title, date[0], route) : draft.rename(index, title, date[0], route);
                if (change(next)) {
                    pendingEdit = null;
                    if (index < 0) { selectedDay = draft.days.size() - 1; render(); }
                    dialog.dismiss();
                }
                else error.setText("不能更改已到访站点所属的日期。");
            } catch (IllegalArgumentException invalid) {
                error.setText("请填写名称，日期按天先后排且不能重复（1900–2200 年）。");
            }
        });
        // Recreation with the calendar still open (#452): reopen it
        // over the restored form on the tentative selection. The
        // outer date stays the old one until the picker confirms;
        // cancelling the picker keeps it too.
        if (restoredPickerDate != null && !frozen)
            showDatePicker(restoredPickerDate, index, name, date, choose);
    }

    /**
     * Show the inner calendar seeded with {@code initial}. Only its
     * confirm writes into the outer form; the showing dialog is
     * tracked so recreation can save its tentative selection (#452).
     */
    private void showDatePicker(LocalDate initial, int index, EditText name,
                                LocalDate[] date, Button choose) {
        DatePickerDialog picker = new DatePickerDialog(this,
            (view, year, month, day) -> {
                date[0] = LocalDate.of(year, month + 1, day);
                pendingEdit = new ItineraryDays.DayEditDraft(
                    index, name.getText().toString(), date[0]);
                choose.setText(ItineraryDays.dateLabel(date[0]));
            }, initial.getYear(), initial.getMonthValue() - 1,
            initial.getDayOfMonth());
        // Match the model's 1900-2200 range (#446): the system
        // picker's default year list stops at 2100.
        picker.getDatePicker().setMinDate(
            ItineraryDays.pickerMinMillis(ZoneId.systemDefault()));
        picker.getDatePicker().setMaxDate(
            ItineraryDays.pickerMaxMillis(ZoneId.systemDefault()));
        // Re-seed after widening (#688): construction already
        // clamped a post-2100 initial date inside the calendar
        // grid to the system cap, and widening the range alone
        // does not resync it -- header said 2150 while the grid
        // showed 2100-12-31. updateDate now that the full range
        // applies makes header, month and highlight agree; the
        // outer form still only changes on confirm.
        picker.updateDate(initial.getYear(),
            initial.getMonthValue() - 1, initial.getDayOfMonth());
        openDatePicker = picker;
        picker.setOnDismissListener(d -> {
            if (openDatePicker == picker) openDatePicker = null;
        });
        picker.show();
    }

    private void chooseDay(ItineraryRoute.Stop stop, int source) {
        List<String> labels = new ArrayList<>();
        List<Integer> targets = new ArrayList<>();
        for (int i = 0; i < draft.days.size(); i++) if (i != source) {
            ItineraryDays.Day target = draft.days.get(i);
            labels.add((i + 1) + ". " + target.name + (target.date == null ? "" : " · " + ItineraryDays.dateLabel(target.date)));
            targets.add(i);
        }
        new AlertDialog.Builder(this).setTitle("移动 " + stop.name)
            .setItems(labels.toArray(new String[0]), (dialog, which) ->
                change(draft.move(stop.id, targets.get(which), original.entry.route)))
            .setNegativeButton("取消", null).show();
    }

    private boolean change(ItineraryDays next) {
        return change(next, false);
    }

    private boolean change(ItineraryDays next, boolean restore) {
        boolean keeps = restore
            ? next.keepsVisitedOnRestore(original.days, original.visited)
            : next.keepsEditedVisited(original.days, original.visited);
        if (busy || !keeps) {
            status.setText("不能移动已到访的站点，也不能改它所属的日期。");
            return false;
        }
        draft = next;
        restoreSingle = restore;
        saveNotice = null;
        render();
        return true;
    }

    private void persist() {
        if (busy || !dirty()) return;
        busy = true;
        saveNotice = null;
        render();
        ItineraryDays next = draft;
        ItineraryDayStore.State before = original;
        // Accepted save (#496): register it so a page recreated
        // during the write stays busy and receives the outcome.
        SAVE_MAILBOX.begin(id, next.json());
        IO.execute(() -> {
            ItineraryDayStore.Result outcome = ItineraryDayStore.Result.UNAVAILABLE;
            ItineraryDayStore.State saved = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                outcome = ItineraryDayStore.save(store, before, next, restoreSingle);
                if (outcome == ItineraryDayStore.Result.SAVED) {
                    // Committed is committed (#196): a failed read-back
                    // must not turn this into "not saved" and invite a
                    // stale-token retry. Re-read once to confirm; the
                    // UI falls back to the committed state if that
                    // fails too.
                    try { saved = ItineraryDayStore.load(store, id); }
                    catch (RuntimeException ignored) { }
                    if (saved == null) {
                        try { saved = ItineraryDayStore.load(store, id); }
                        catch (RuntimeException ignored) { }
                    }
                }
            } catch (RuntimeException ignored) { }
            ItineraryDayStore.Result result = outcome;
            ItineraryDayStore.State reloaded = saved;
            runOnUiThread(() -> {
                boolean committedUnread = reloaded == null
                    && result == ItineraryDayStore.Result.SAVED;
                String message = reloaded != null ? "已保存到本机。"
                    : committedUnread ? "已保存到本机，暂时无法回读确认；重新打开可核对。"
                    : result == ItineraryDayStore.Result.VISITED ? "有站点刚标记为到访，不能保存本次移动。"
                    : result == ItineraryDayStore.Result.CHANGED ? "行程已更新。请回到历史行程重新打开。"
                    : "暂时无法保存，未丢弃当前编辑。";
                if (!active()) {
                    // Rotation destroyed this page mid-write (#496):
                    // hand the outcome to the restored page instead
                    // of discarding it with this callback. Nothing
                    // is written again; the draft rides in saved
                    // state and its save button is the retry entry.
                    SAVE_MAILBOX.publish(new ItineraryDaysSaveMailbox.Outcome(
                        id, next.json(), before.stored,
                        before.entry.routeJson,
                        result == ItineraryDayStore.Result.SAVED, message));
                    return;
                }
                SAVE_MAILBOX.settle(id);
                busy = false;
                if (reloaded != null) original = reloaded;
                else if (committedUnread) original = ItineraryDayStore.committed(before, next);
                if (reloaded != null || committedUnread)
                    draft = original.days.beginEdit(original.entry.route);
                saveNotice = message;
                render();
            });
        });
    }

    /**
     * The accepted save settled on this (restored) page (#496).
     * Failure keeps the recovered draft and says the save did not
     * land, with the save button as the retry entry; success
     * advances a still-pre-save view to the committed layout.
     * Consuming never starts another write.
     */
    private boolean handleSaveOutcome(ItineraryDaysSaveMailbox.Outcome outcome) {
        if (outcome.tripId != id) return false;
        // Not read back yet: refuse, so the mailbox keeps holding
        // the outcome instead of this instance field-keeping it --
        // a second rotation before read-back used to drop the
        // failure reason while the draft survived (#664). The
        // load's completion re-attaches and it is delivered then,
        // once, to a page for this same trip; never re-written.
        if (original == null) return false;
        busy = false;
        if (outcome.success && dirty()
                && draft.json().equals(outcome.draftJson)
                && Objects.equals(original.stored, outcome.beforeStored)
                && original.entry.routeJson.equals(outcome.routeJson)) {
            // This page read the pre-save record; the write has
            // since committed, so advance to that layout instead
            // of inviting a stale-token re-save.
            original = ItineraryDayStore.committed(original, draft);
            draft = original.days.beginEdit(original.entry.route);
        }
        saveNotice = outcome.message;
        render();
        return true;
    }

    @Override protected void onDestroy() {
        SAVE_MAILBOX.detach(saveListener);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (busy) return;
        if (!hasUnsavedDraft()) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setTitle("放弃未保存的分天安排？")
            .setNegativeButton("继续编辑", null).setPositiveButton("放弃修改", (d, w) -> finish()).show();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt(STATE_SELECTED_DAY, selectedDay);
        if (original == null && pendingRestore != null) {
            // This page never loaded the record -- the read failed
            // transiently (#476), found nothing plannable, or is
            // still in flight -- so it has no draft of its own to
            // save. Carry the restored identity, draft and edit
            // form through unchanged (#495) instead of saving an
            // empty state that drops the unsaved arrangement: the
            // next successful load identity-checks BEFORE/ROUTE
            // against the record before applying DRAFT, exactly as
            // the first load would have, and nothing is written.
            for (String key : new String[]{BEFORE, ROUTE, DRAFT, EDIT}) {
                String value = pendingRestore.getString(key);
                if (value != null) out.putString(key, value);
            }
            if (pendingRestore.containsKey(DRAFT_ORIGINS))
                out.putIntArray(DRAFT_ORIGINS, pendingRestore.getIntArray(DRAFT_ORIGINS));
            if (pendingRestore.containsKey(PICKER_DATE))
                out.putLong(PICKER_DATE, pendingRestore.getLong(PICKER_DATE));
            if (pendingRestore.getBoolean(RESTORE_SINGLE))
                out.putBoolean(RESTORE_SINGLE, true);
        } else if (dirty() || pendingEdit != null) {
            out.putString(BEFORE, original.stored);
            out.putString(ROUTE, original.entry.routeJson);
            if (dirty()) {
                out.putString(DRAFT, draft.json());
                out.putIntArray(DRAFT_ORIGINS, draft.editOrigins());
                out.putBoolean(RESTORE_SINGLE, restoreSingle);
            }
            if (pendingEdit != null) out.putString(EDIT, pendingEdit.encode());
            // Calendar still open (#452): save its tentative
            // selection as-is; it is not the form's date yet.
            if (pendingEdit != null && openDatePicker != null
                    && openDatePicker.isShowing()) {
                android.widget.DatePicker widget = openDatePicker.getDatePicker();
                try {
                    out.putLong(PICKER_DATE, LocalDate.of(widget.getYear(),
                        widget.getMonth() + 1, widget.getDayOfMonth()).toEpochDay());
                } catch (RuntimeException invalid) { /* form alone restores */ }
            }
        }
        super.onSaveInstanceState(out);
    }

    private boolean dirty() { return draft != null && !draft.json().equals(original.days.json()); }

    /**
     * Anything back would silently throw away (#720): the displayed
     * unsaved draft, or -- after recreation while the trip still
     * cannot be read -- the draft held in pendingRestore that the
     * retry page would restore. That held draft has draft == null,
     * so dirty() alone let back exit unconfirmed and lose it. A
     * load-failure page holding no draft still exits directly.
     */
    private boolean hasUnsavedDraft() {
        return dirty() || (original == null && pendingRestore != null
            && pendingRestore.getString(DRAFT) != null);
    }
    private boolean active() { return !isFinishing() && !isDestroyed(); }
    private Button control(String label, View.OnClickListener listener) {
        Button button = button(label, listener);
        button.setEnabled(!busy);
        return button;
    }
    private Button button(String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        TravelUi.soften(this, button, 0x8cd9ecec, TravelUi.BLUE, 16);
        button.setOnClickListener(listener);
        return button;
    }
    private int dp(int value) { return TravelUi.dp(this, value); }
}
