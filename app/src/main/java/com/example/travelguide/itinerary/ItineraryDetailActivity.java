package com.example.travelguide.itinerary;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Independent reading page for one history trip (issue #46), replacing
 * the AlertDialog old text records used to open in. Device trips are
 * re-read by id so long snapshots never ride an Intent; legacy account
 * records carry their fields. Title, back arrow and action hierarchy
 * match the notes detail page.
 */
public final class ItineraryDetailActivity extends Activity {
    private static final String EXTRA_ID = "detail_id";
    private static final String EXTRA_SCHEDULED = "detail_scheduled";
    private static final String EXTRA_TITLE = "detail_title";
    private static final String EXTRA_SNAPSHOT = "detail_snapshot";
    private static final String EXTRA_PREFERENCES = "detail_preferences";
    private static final String EXTRA_DEMO = "detail_demo";
    private static final String EXTRA_CREATED = "detail_created";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout body;
    private long id;
    private Boolean scheduled;
    /** Saved day layout groups for the stop chain (#687); empty
     *  when unscheduled or the layout could not be read. */
    private List<String> dayLabels = List.of();
    private List<List<String>> dayStopNames = List.of();
    /** The latest refresh read the record but not its day layout
     *  (#705): the page shows the last read groups for this route
     *  version, or the newly read route order (#848), and
     *  offers an in-page retry. Cleared only by a successful
     *  layout read or a confirmed unscheduled trip. */
    private boolean dayLayoutStale;
    private long loadGeneration;
    private boolean resumedOnce;
    /** Last successfully read record, kept across a failed refresh (#405). */
    private DeviceItineraryStore.Entry lastEntry;
    /**
     * The same record retained process-wide across recreation (#484):
     * rotation destroys this instance, and the recreated page's first
     * re-read may hit a temporary store failure — without this it had
     * nothing to keep and the readable page vanished. Keyed by record
     * id, latest only, UI-thread confined; a long snapshot stays out
     * of the Intent/Bundle. A confirmed missing record clears it.
     */
    private static long retainedId;
    private static DeviceItineraryStore.Entry retainedEntry;
    private static Boolean retainedScheduled;
    private static List<String> retainedDayLabels = List.of();
    private static List<List<String>> retainedDayStopNames = List.of();
    private static boolean retainedDayLayoutStale;

    public static Intent open(Activity host, DeviceItineraryStore.Entry entry,
                              boolean legacy, Boolean scheduled) {
        Intent intent = new Intent(host, ItineraryDetailActivity.class);
        // Absent extra = schedule state unknown (#225), not unscheduled.
        if (scheduled != null) intent.putExtra(EXTRA_SCHEDULED, scheduled);
        if (legacy) {
            intent.putExtra(EXTRA_TITLE, entry.title)
                .putExtra(EXTRA_SNAPSHOT, entry.snapshot)
                .putExtra(EXTRA_PREFERENCES, entry.preferences)
                .putExtra(EXTRA_DEMO, entry.demo)
                .putExtra(EXTRA_CREATED, entry.createdAt);
        } else {
            intent.putExtra(EXTRA_ID, entry.id);
        }
        return intent;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getLongExtra(EXTRA_ID, 0);
        scheduled = getIntent().hasExtra(EXTRA_SCHEDULED)
            ? getIntent().getBooleanExtra(EXTRA_SCHEDULED, false) : null;
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        body = TravelUi.column(this);
        body.setPadding(dp(20), dp(14), dp(20), dp(24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        View tabs = TravelUi.tabs(this, TravelUi.Tab.ME);
        TravelUi.dock(this, root, tabs);
        setContentView(root);
        TravelUi.reveal(tabs, 3 * TravelUi.STAGGER_STEP_MS);
        if (id > 0) {
            // Recreated after rotation: show the last readable version
            // of this same record at once, then re-read — a temporary
            // failure marks it stale instead of blanking the page,
            // and a successful re-read still wins (#484).
            if (retainedEntry != null && retainedId == id) {
                lastEntry = retainedEntry;
                scheduled = retainedScheduled;
                dayLabels = retainedDayLabels;
                dayStopNames = retainedDayStopNames;
                dayLayoutStale = retainedDayLayoutStale;
                render(lastEntry, false);
            }
            loadDeviceTrip();
        } else render(legacyEntry());
    }

    @Override protected void onResume() {
        super.onResume();
        // Returning from the map/days page may have saved a changed
        // route for this same record: re-read it so the title, stop
        // chain and map entry show the current version, not the one
        // first opened (#325). The first resume follows onCreate's
        // load, and legacy records carried in the Intent have no
        // device record to re-read.
        if (!resumedOnce) {
            resumedOnce = true;
            return;
        }
        if (id > 0) loadDeviceTrip();
    }

    private DeviceItineraryStore.Entry legacyEntry() {
        Intent intent = getIntent();
        return new DeviceItineraryStore.Entry(
            intent.getStringExtra(EXTRA_TITLE),
            intent.getStringExtra(EXTRA_PREFERENCES),
            intent.getStringExtra(EXTRA_SNAPSHOT),
            intent.getBooleanExtra(EXTRA_DEMO, false),
            intent.getLongExtra(EXTRA_CREATED, 0));
    }

    private void loadDeviceTrip() {
        long generation = ++loadGeneration;
        // Only a first load replaces the page with "loading"; a
        // refresh keeps the readable content on screen until the
        // outcome is known (#405).
        if (lastEntry == null) render(null, HistoryDetail.LoadState.LOADING);
        io.execute(() -> {
            DeviceItineraryStore.Entry found = null;
            Boolean dayScheduled = scheduled;
            List<String> loadedDayLabels = List.of();
            List<List<String>> loadedDayStopNames = List.of();
            boolean failed = false;
            boolean dayLayoutFailed = false;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                found = store.get(id);
                // The day-schedule state is part of the current
                // record too: returning from the days page must not
                // keep the label from first open (#325). A failed
                // lookup is unknown, never unscheduled (#225).
                try {
                    dayScheduled = ItineraryDayStore.hasSchedule(store, id);
                    // The stop chain follows the saved layout, not
                    // the original route order (#687). A layout
                    // that no longer parses leaves the groups empty
                    // and HistoryDetail labels the chain as the
                    // original order instead.
                    ItineraryDays layout = Boolean.TRUE.equals(dayScheduled)
                        && found != null
                        ? ItineraryDayStore.layout(store, id, found.route)
                        : null;
                    if (layout != null) {
                        List<String> labels = new ArrayList<>();
                        List<List<String>> groups = new ArrayList<>();
                        for (ItineraryDays.Day day : layout.days) {
                            labels.add(day.name + (day.date == null ? ""
                                : " · " + ItineraryDays.dateLabel(day.date)));
                            List<String> names = new ArrayList<>();
                            for (String stopId : day.stopIds)
                                for (ItineraryRoute.Stop stop : found.route.stops())
                                    if (stop.id.equals(stopId)) names.add(stop.name);
                            groups.add(names);
                        }
                        loadedDayLabels = labels;
                        loadedDayStopNames = groups;
                    }
                } catch (RuntimeException unknown) {
                    // Only the day layout failed (#705): the record
                    // itself is fresh, so this is not a whole-page
                    // failure. The UI keeps earlier groups only when
                    // they describe this exact saved route.
                    dayScheduled = null;
                    dayLayoutFailed = true;
                    loadedDayLabels = List.of();
                    loadedDayStopNames = List.of();
                }
            } catch (RuntimeException error) {
                // A finished-but-failed read is a terminal state with a
                // retry, never an endless "loading" (#324).
                failed = true;
            }
            DeviceItineraryStore.Entry entry = found;
            Boolean currentScheduled = dayScheduled;
            List<String> currentDayLabels = loadedDayLabels;
            List<List<String>> currentDayStopNames = loadedDayStopNames;
            boolean loadFailed = failed;
            boolean layoutFailed = dayLayoutFailed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != loadGeneration) return;
                switch (HistoryDetail.refresh(lastEntry != null, entry != null, loadFailed)) {
                    case FRESH -> {
                        scheduled = currentScheduled;
                        // Compare before replacing lastEntry. It also
                        // owns the groups restored from the process cache.
                        // Don't attach a previous route's groups to this
                        // fresh row (#848), even under the same trip id.
                        boolean sameRoute = lastEntry != null && entry.routeJson != null
                            && entry.routeJson.equals(lastEntry.routeJson);
                        if (!layoutFailed || !sameRoute) {
                            dayLabels = currentDayLabels;
                            dayStopNames = currentDayStopNames;
                        }
                        dayLayoutStale = layoutFailed;
                        lastEntry = entry;
                        retainedId = id;
                        retainedEntry = entry;
                        retainedScheduled = currentScheduled;
                        retainedDayLabels = dayLabels;
                        retainedDayStopNames = dayStopNames;
                        retainedDayLayoutStale = dayLayoutStale;
                        render(entry, false);
                    }
                    // Temporary read failure: the record is still
                    // there, so keep showing the last readable
                    // version and say it may be out of date (#405).
                    case STALE -> render(lastEntry, true);
                    case FAILED -> render(null, HistoryDetail.LoadState.FAILED);
                    case MISSING -> {
                        lastEntry = null;
                        if (retainedId == id) {
                            retainedId = 0;
                            retainedEntry = null;
                            retainedScheduled = null;
                            retainedDayLabels = List.of();
                            retainedDayStopNames = List.of();
                            retainedDayLayoutStale = false;
                        }
                        dayLayoutStale = false;
                        render(null, HistoryDetail.LoadState.MISSING);
                    }
                }
            });
        });
    }

    private void render(DeviceItineraryStore.Entry entry) {
        render(entry, false);
    }

    private void render(DeviceItineraryStore.Entry entry, boolean stale) {
        render(entry, HistoryDetail.LoadState.MISSING, stale);
    }

    private void render(DeviceItineraryStore.Entry entry, HistoryDetail.LoadState state) {
        render(entry, state, false);
    }

    private void render(DeviceItineraryStore.Entry entry, HistoryDetail.LoadState state,
                        boolean stale) {
        body.removeAllViews();
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(TravelUi.backButton(this, false, this::finish));
        titleRow.addView(TravelUi.heading(this, "行程详情", 28),
            new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(titleRow);
        if (entry == null) {
            TextView message = TravelUi.text(this, state.message(),
                15, TravelUi.SECONDARY, false);
            message.setPadding(0, dp(18), 0, 0);
            body.addView(message);
            if (state.retryable()) {
                Button retry = action("重新读取", true, v -> loadDeviceTrip());
                LinearLayout.LayoutParams retryParams =
                    new LinearLayout.LayoutParams(-1, -2);
                retryParams.topMargin = dp(14);
                body.addView(retry, retryParams);
            }
            return;
        }
        List<String> stops = new ArrayList<>();
        if (entry.route != null)
            for (ItineraryRoute.Stop stop : entry.route.stops()) stops.add(stop.name);
        HistoryDetail detail = HistoryDetail.of(entry.title,
            DateFormat.format("yyyy年M月d日 HH:mm", entry.createdAt).toString(),
            entry.demo, entry.snapshot, entry.preferences, stops, scheduled,
            entry.routeEdited(), dayLabels, dayStopNames);

        if (stale || dayLayoutStale) {
            TextView notice = TravelUi.text(this,
                stale ? "暂时未能更新，显示的是上次读取的内容。"
                    : !dayLabels.isEmpty()
                        ? "分天安排暂时未能更新，显示的是上次读取的分组。"
                        : "分天状态暂时无法读取，按当前保存的站点顺序显示。",
                13, TravelUi.SECONDARY, false);
            notice.setPadding(0, dp(12), 0, 0);
            body.addView(notice);
            Button retry = action("重新读取", false, v -> loadDeviceTrip());
            LinearLayout.LayoutParams retryParams =
                new LinearLayout.LayoutParams(-1, -2);
            retryParams.topMargin = dp(10);
            body.addView(retry, retryParams);
        }
        LinearLayout card = TravelUi.card(this);
        card.setPadding(0, 0, 0, dp(18));
        card.setClipToOutline(true);
        card.addView(GlassDetails.coverWithGlassChip(this, entry.title, "", 110, 24, true));
        LinearLayout content = TravelUi.column(this);
        content.setPadding(dp(18), dp(16), dp(18), 0);
        card.addView(content);
        TextView title = TravelUi.text(this, detail.title, 20, TravelUi.INK, true);
        title.setLineSpacing(0, 1.2f);
        content.addView(title);
        TextView caption = TravelUi.text(this, detail.caption, 13, TravelUi.SECONDARY, false);
        caption.setPadding(0, dp(5), 0, 0);
        content.addView(caption);
        if (!detail.stopChain.isEmpty()) {
            TextView chain = TravelUi.text(this, detail.stopChain, 14, TravelUi.BLUE, true);
            chain.setPadding(0, dp(12), 0, 0);
            chain.setLineSpacing(0, 1.3f);
            content.addView(chain);
        }
        TextView text = TravelUi.text(this, detail.body, 15, TravelUi.INK, false);
        text.setPadding(0, dp(14), 0, 0);
        text.setLineSpacing(0, 1.35f);
        text.setTextIsSelectable(true);
        content.addView(text);
        if (detail.showPreferences) {
            content.addView(TravelUi.section(this, "偏好"));
            TextView prefs = TravelUi.text(this, detail.preferences, 15, TravelUi.INK, false);
            prefs.setLineSpacing(0, 1.35f);
            prefs.setTextIsSelectable(true);
            content.addView(prefs);
        }
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.topMargin = dp(16);
        body.addView(card, cardParams);

        if (detail.showMapAction) {
            LinearLayout actions = new LinearLayout(this);
            Button map = action(detail.mapActionLabel, true,
                v -> startActivity(ItineraryRouteActivity.open(this, id)));
            actions.addView(map, new LinearLayout.LayoutParams(0, -2, 1));
            Button days = action("分天安排", false,
                v -> startActivity(ItineraryDaysActivity.open(this, id)));
            LinearLayout.LayoutParams daysParams = new LinearLayout.LayoutParams(0, -2, 1);
            daysParams.leftMargin = dp(10);
            actions.addView(days, daysParams);
            LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
            actionsParams.topMargin = dp(14);
            body.addView(actions, actionsParams);
        }
        TravelUi.enterStagger(body);
    }

    private Button action(String label, boolean filled, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        if (filled) TravelUi.soften(this, button, TravelUi.BLUE, TravelUi.WHITE, 18);
        else TravelUi.soften(this, button, 0x8cd9ecec, TravelUi.BLUE, 18);
        button.setOnClickListener(listener);
        return button;
    }

    @Override protected void onDestroy() { io.shutdownNow(); super.onDestroy(); }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
