package com.example.travelguide.itinerary;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.ui.GlassDetails;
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
    private static final String PREPARING_EXPORT = "history_preparing_export";
    private static final String LOADED_OLDEST_ID = "history_loaded_oldest_id";
    private static final String LOADED_OLDEST_CREATED_AT = "history_loaded_oldest_created_at";
    private static final String HELD_EXPORT = "history_held_export";
    private static final String HELD_EXPORT_FAILED = "history_held_export_failed";
    private static final String PENDING_HISTORY_IMPORT = "history_pending_import";
    private static final String ANCHOR_ID = "history_anchor_id";
    private static final String ANCHOR_INDEX = "history_anchor_index";
    private static final String ANCHOR_OFFSET = "history_anchor_offset";
    // Transfer outcome mailbox (#424): survives recreation so a
    // write that settles after rotation still reports to the
    // restored page instead of the destroyed instance.
    private static final HistoryTransferMailbox TRANSFER = new HistoryTransferMailbox();
    private final HistoryTransferMailbox.Listener transferListener =
        new HistoryTransferMailbox.Listener() {
            @Override public void onOutcome(String status, boolean reload) {
                deliverTransfer(status, reload);
            }

            @Override public void onSettled(long token) {
                // Settling runs on the transfer's IO thread; the
                // adopted occupation is UI state (#635).
                runOnUiThread(() -> {
                    releaseAdoptedTransfer(token);
                    showPreparedExport();
                });
            }
        };
    private boolean legacy, importingOrExporting, loadingOlder;
    // Token of another page's transfer whose shared occupation
    // this page adopted (#606), or 0. Recorded so settling that
    // exact transfer releases this page's copy (#635) instead of
    // leaving import/export dead here; this page's own picker,
    // preparing export and import outcome keep their own guards.
    private long adoptedTransfer;
    private boolean pickerOpen;
    private boolean exportPreparationRunning;
    // The last refresh failed over a list already read (#573): the
    // retained list renders with a retry instead of being dropped.
    private boolean refreshFailed;
    private List<DeviceItineraryStore.Entry> shown;
    /** Trips older than the oldest shown; -1 while unknown. */
    private int shownOlder = -1;
    private byte[] pendingExport;
    // An export still being prepared (picker not yet shown), so rotation
    // during preparation re-prepares the same trip instead of silently
    // swallowing the tap (#342).
    private HistoryPendingExport preparingExport;
    // A prepared export (or its failure) waiting for this page to come
    // back to the front before the picker/notice may show (#242).
    private final HistoryExportGate exportGate = new HistoryExportGate();
    private boolean heldExportFailed;
    private LinearLayout list;
    private ScrollView scrollView;
    /** Day-scheduled trip ids; null when that lookup failed (#225). */
    private Set<Long> scheduled = Collections.emptySet();
    /**
     * Saved day layouts by trip id for the card distance (#463). A
     * scheduled trip absent here had an unreadable layout: its card
     * must not fall back to the original-order total.
     */
    private java.util.Map<Long, ItineraryDays> dayLayouts = Collections.emptyMap();
    // Oldest-loaded boundary restored from saved state (#239): the new
    // instance has loaded nothing yet, but its first refresh must re-read
    // the whole interval the old instance had expanded, not page one.
    private long restoredOldestId = -1;
    private long restoredOldestCreatedAt;
    // A history import still running (or finished but not yet shown)
    // across recreation (#450): retained in-process so the recreated
    // page receives the one run's outcome instead of silence. The
    // import is never re-run, so a saved trip cannot duplicate.
    private static HistoryPendingImport retainedHistoryImport;
    private HistoryPendingImport attachedHistoryImport;
    private final Runnable historyImportWakeup = () -> runOnUiThread(() -> {
        deliverHistoryImportOutcome();
        showPreparedExport();
    });
    // Visible-record anchor restored from saved state (#488): the
    // first render with entries scrolls back to that record (or its
    // nearest surviving neighbour), then the anchor is consumed.
    // A same-instance refresh captures the same anchor before
    // rebuilding (#729), so a trip saved above the visible record
    // does not shift the viewport to a different record.
    private HistoryScrollAnchor restoredAnchor = HistoryScrollAnchor.none();
    private final List<View> rowViews = new ArrayList<>();
    private final List<Long> rowIds = new ArrayList<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        legacy = getIntent().getBooleanExtra(LEGACY_ACCOUNT, false);
        if (state != null) {
            // The expanded-range boundary rides in saved state for
            // legacy history too (#351); export state is guest-only.
            restoredOldestId = state.getLong(LOADED_OLDEST_ID, -1);
            restoredOldestCreatedAt = state.getLong(LOADED_OLDEST_CREATED_AT);
            restoredAnchor = HistoryScrollAnchor.restore(
                state.getLong(ANCHOR_ID, -1),
                state.getInt(ANCHOR_INDEX, -1),
                state.getInt(ANCHOR_OFFSET));
        }
        if (state != null && !legacy) {
            pendingExport = state.getByteArray(PENDING_EXPORT);
            heldExportFailed = state.getBoolean(HELD_EXPORT_FAILED);
            // A handoff held when the process died is still owed on
            // resume; without this the restored payload would block
            // every later import/export with no picker ever showing.
            if (state.getBoolean(HELD_EXPORT)) exportGate.prepared();
            preparingExport = HistoryPendingExport.restore(state.getLong(PREPARING_EXPORT));
            // A prepared payload already saved means the picker handoff
            // owns the export; never prepare a second copy.
            if (pendingExport != null) preparingExport = null;
        }
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        scrollView = new ScrollView(this);
        scrollView.setClipToPadding(false);
        list = TravelUi.column(this);
        list.setPadding(dp(20), dp(14), dp(20), dp(18));
        scrollView.addView(list);
        root.addView(scrollView, new LinearLayout.LayoutParams(-1, 0, 1));
        View tabs = TravelUi.tabs(this, TravelUi.Tab.ME);
        TravelUi.dock(this, root, tabs);
        setContentView(root);
        TravelUi.reveal(tabs, 3 * TravelUi.STAGGER_STEP_MS);
        render(null, "正在读取本机行程…", -1);
        // A write started by the destroyed instance is still running:
        // this page must not start a second transfer over it (#424).
        // Adopt that busy state before re-preparing below: preparation
        // is not a transfer, so assigning the busy flag afterwards
        // would overwrite the flag prepareExport sets and reopen the
        // import/export entries over the preparing export (#574).
        // Busy and its token come from one consistent read (#653):
        // reading them separately let a settle landing between the
        // reads strand busy=true with token 0, which no release path
        // can clear. No active token, no adopted busy mark.
        if (!legacy) {
            long active = TRANSFER.activeToken();
            importingOrExporting = active != 0;
            adoptedTransfer = active;
        }
        // Rotation during preparation: this instance re-prepares the
        // same confirmed export; the destroyed instance drops its own
        // payload, so the picker still opens at most once (#342).
        if (preparingExport != null) prepareExport(preparingExport.tripId);
        // An import was running when recreation hit (#450): receive
        // that one run's outcome here instead of dropping it. Never
        // re-import: the first run may already have saved the trip.
        // Backing out mid-import and reopening history (#778) leaves
        // no saved state, so attach the retained outcome either way;
        // only a saved-state-marked import whose retained outcome is
        // gone (process death) is honestly unconfirmed.
        if (!legacy) {
            boolean owed = state != null
                && state.getBoolean(PENDING_HISTORY_IMPORT);
            boolean retained = retainedHistoryImport != null
                && !retainedHistoryImport.isConsumed();
            attachRetainedHistoryImport();
            if (owed && !retained) {
                retainedHistoryImport = null;
                notifyUser("导入结果未能确认，请先查看列表，避免重复导入。");
            }
        }
    }

    @Override protected void onDestroy() {
        // Stop receiving the import outcome; it stays retained for
        // the recreated instance (#450).
        if (attachedHistoryImport != null)
            attachedHistoryImport.detach(historyImportWakeup);
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        exportGate.resumed();
        refresh();
        // Another history page for this same library may still be
        // writing a file (#606): a page created now would adopt
        // that shared busy state in onCreate, and this older page
        // returning to the front must adopt it too instead of
        // opening a second import/export over the write. Only ever
        // set, never clear, so this page's own local busy states
        // (preparing export, picker open) survive; the outcome
        // delivered via attach below releases it when settled.
        // An adopted transfer that settled while this page was
        // paused released the shared flag but not this page's
        // copy (#635): give the copy back before re-adopting
        // whatever is in flight now.
        if (!legacy) releaseAdoptedTransfer(adoptedTransfer);
        // One consistent read for busy plus token (#653): a settle
        // between separate reads left busy=true with token 0 and
        // both file buttons dead for good. Only ever set here, so
        // this page's own local busy states survive a quiet mailbox.
        if (!legacy) {
            long active = TRANSFER.activeToken();
            if (active != 0) {
                importingOrExporting = true;
                adoptedTransfer = active;
            }
        }
        // Collect a transfer outcome that settled while this page
        // was recreated or paused (#424); delivered exactly once.
        if (!legacy) TRANSFER.attach(transferListener);
        // A retained import outcome nobody claimed yet (#778): the
        // page that started it was finished mid-import, or this page
        // sat underneath it. Claim it here so success/failure shows
        // exactly once instead of being retained forever.
        attachRetainedHistoryImport();
        // Deliver any previous result before opening a held picker.
        showPreparedExport();
    }

    @Override protected void onPause() {
        exportGate.paused();
        TRANSFER.detach(transferListener);
        super.onPause();
    }

    private void refresh() {
        // Anchor on the oldest trip already loaded (first page plus any
        // older pages) so returning from a detail page re-reads that whole
        // interval instead of only the newest page (#149). Nothing loaded
        // yet (first open) still reads just the first screen.
        List<DeviceItineraryStore.Entry> loaded = shown;
        DeviceItineraryStore.Entry oldestLoaded = loaded != null && !loaded.isEmpty()
            ? loaded.get(loaded.size() - 1) : null;
        // After recreation nothing is loaded yet; the restored boundary
        // (#239) stands in for the oldest loaded trip until the first
        // refresh lands and `shown` carries the interval again.
        long boundaryId = oldestLoaded != null ? oldestLoaded.id : restoredOldestId;
        long boundaryCreatedAt = oldestLoaded != null ? oldestLoaded.createdAt
            : restoredOldestCreatedAt;
        IO.execute(() -> {
            List<DeviceItineraryStore.Entry> values = null;
            int older = -1;
            Set<Long> layouts = Collections.emptySet();
            java.util.Map<Long, ItineraryDays> layoutsById = Collections.emptyMap();
            String message = "暂时无法读取本机行程。";
            try {
                if (legacy) {
                    try (AccountStore account = new AccountStore(this)) {
                        values = new java.util.ArrayList<>();
                        // Same expanded-interval refresh as guest
                        // history (#351): re-read from the oldest
                        // loaded legacy trip, not just page one.
                        List<ItineraryEntry> page = boundaryId > 0
                            ? account.listItinerariesFrom(boundaryId)
                            : account.listItineraries();
                        for (ItineraryEntry e : page)
                            values.add(new DeviceItineraryStore.Entry(e.id, e.title, e.preferences, e.snapshot, e.demo, e.createdAt));
                        // Only trips below the oldest shown are
                        // "older"; a newer save meanwhile is not (#336).
                        // The count fails alone (#449): trips already
                        // read stay shown, remainder unknown (-1).
                        try {
                            older = values.isEmpty() ? 0 : account.countItinerariesBefore(
                                values.get(values.size() - 1).id);
                        } catch (RuntimeException countFailed) {
                            older = -1;
                        }
                        message = "这个旧账号还没有历史行程。";
                    }
                } else {
                    try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                        values = boundaryId >= 0
                            ? store.listLoadedFrom(boundaryId, boundaryCreatedAt)
                            : store.list();
                        // The count fails alone (#449): trips already
                        // read stay shown, remainder unknown (-1).
                        try {
                            older = values.isEmpty() ? 0
                                : store.countOlderThan(values.get(values.size() - 1));
                        } catch (RuntimeException countFailed) {
                            older = -1;
                        }
                        // The schedule flags only label the cards; their
                        // failure must not hide a list that read fine.
                        // Null marks the state unknown (#225).
                        try {
                            layouts = ItineraryDayStore.savedIds(store);
                            layoutsById = readDayLayouts(store, layouts, values);
                        } catch (RuntimeException unreadable) {
                            layouts = null;
                        }
                        message = "还没有保存过行程。";
                    }
                }
            } catch (RuntimeException ignored) {
                values = null;
            }
            List<DeviceItineraryStore.Entry> display = values;
            String empty = message;
            int displayOlder = older;
            Set<Long> knownSchedules = layouts;
            java.util.Map<Long, ItineraryDays> knownLayouts = layoutsById;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    if (display == null && shown != null && !shown.isEmpty()) {
                        // One failed read must not drop the expanded
                        // range (#573): keep the list already read --
                        // its oldest entry is the boundary the retry
                        // derives from `shown` -- and its schedule /
                        // layout labels, instead of rendering null
                        // over it and falling back to page one.
                        refreshFailed = true;
                        render(shown, empty, shownOlder);
                        return;
                    }
                    refreshFailed = false;
                    scheduled = knownSchedules;
                    dayLayouts = knownLayouts;
                    render(display, empty, displayOlder);
                }
            });
        });
    }

    /**
     * Replaces the list but keeps the viewing position: rebuilding every
     * card would otherwise clamp the scroll back towards the top when
     * returning from a detail page (#149). Restored once the new content
     * has laid out; ScrollView clamps if deletions shrank the list.
     */
    private void render(List<DeviceItineraryStore.Entry> entries, String empty, int older) {
        int parkedY = scrollView == null ? 0 : scrollView.getScrollY();
        // Capture the visible record before rebuilding (#729): a
        // refresh after a new trip was saved above it must land back
        // on that record at its old viewport offset, not on whatever
        // record now sits at the old pixel coordinate. A recreated
        // instance's restored anchor (#488) is the same capture.
        // Parked at the very top there is nothing to preserve: the
        // newly saved trip stays first in view.
        boolean restored = restoredAnchor.isActive();
        HistoryScrollAnchor anchor = captureAnchor();
        renderContent(entries, empty, older);
        if (scrollView == null) return;
        if (entries != null && entries.isEmpty())
            restoredAnchor = HistoryScrollAnchor.none();
        if ((restored || parkedY > 0) && anchor.isActive()
                && entries != null && !entries.isEmpty()) {
            int target = anchor.resolveIndex(rowIds);
            int offset = anchor.offset;
            if (target >= 0 && target < rowViews.size()) {
                View row = rowViews.get(target);
                // Held until layout applies it, so rotating (or
                // re-rendering) before layout re-saves this anchor
                // instead of capturing the not-yet-scrolled list.
                restoredAnchor = anchor;
                scrollView.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override public void onGlobalLayout() {
                            scrollView.getViewTreeObserver()
                                .removeOnGlobalLayoutListener(this);
                            restoredAnchor = HistoryScrollAnchor.none();
                            scrollView.scrollTo(0,
                                Math.max(0, row.getTop() - offset));
                        }
                    });
                return;
            }
        }
        if (parkedY > 0) {
            scrollView.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        scrollView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        scrollView.scrollTo(0, parkedY);
                    }
                });
        }
    }

    /** The first (partly) visible record, for recreation restore (#488). */
    private HistoryScrollAnchor captureAnchor() {
        // A restored anchor not yet scrolled to is still the
        // position to keep; the fresh list sits at the top.
        if (restoredAnchor.isActive()) return restoredAnchor;
        if (scrollView == null || rowViews.isEmpty() || rowIds.isEmpty())
            return restoredAnchor;
        int scrollY = scrollView.getScrollY();
        for (int i = 0; i < rowViews.size(); i++) {
            View row = rowViews.get(i);
            if (row.getBottom() > scrollY)
                return HistoryScrollAnchor.of(rowIds.get(i), i, row.getTop() - scrollY);
        }
        int last = rowViews.size() - 1;
        return HistoryScrollAnchor.of(rowIds.get(last), last,
            rowViews.get(last).getTop() - scrollY);
    }

    private void renderContent(List<DeviceItineraryStore.Entry> entries, String empty, int older) {
        shown = entries;
        shownOlder = older;
        rowViews.clear();
        rowIds.clear();
        list.removeAllViews();
        // Shared glass back disc (#46), same as notes and route pages.
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        titleRow.addView(TravelUi.backButton(this, false, this::finish));
        titleRow.addView(TravelUi.heading(this, "历史行程", 28),
            new LinearLayout.LayoutParams(0, -2, 1));
        list.addView(titleRow);
        if (!legacy) {
            Button importButton = new Button(this);
            importButton.setText("导入行程文件");
            TravelUi.soften(this, importButton, 0x8cd9ecec, TravelUi.BLUE, 16);
            importButton.setOnClickListener(v -> chooseImport());
            add(importButton, 12);
        }
        if (refreshFailed) {
            // The list below is the one already read (#573); retry
            // re-reads from its oldest entry, expanded range intact.
            Button retry = new Button(this);
            retry.setText("刷新失败，已保留当前列表，点按重试");
            retry.setTextSize(13);
            TravelUi.soften(this, retry, 0x8cd9ecec, TravelUi.BLUE, 16);
            retry.setOnClickListener(v -> refresh());
            add(retry, 12);
        }
        if (entries == null && empty.startsWith("正在读取")) {
            add(GlassDetails.skeletonCard(this, empty), 18);
            add(TravelUi.text(this, empty, 13, TravelUi.SECONDARY, false), 10);
            TravelUi.enterStagger(list);
            return;
        }
        if (entries == null || entries.isEmpty()) {
            // Glass empty state; the original message stays, with one way forward.
            if (entries == null) {
                add(GlassDetails.emptyCard(this, "西湖", empty, "重试", v -> refresh()), 18);
            } else {
                add(GlassDetails.emptyCard(this, "西湖", empty, "去对话规划行程",
                    v -> startActivity(new Intent(this, ItineraryActivity.class))), 18);
            }
            TravelUi.enterStagger(list);
            return;
        }
        // Timeline card stream: date badge rail on the left, whole card jumps.
        for (int position = 0; position < entries.size(); position++) {
            DeviceItineraryStore.Entry item = entries.get(position);
            LinearLayout row = new LinearLayout(this);
            LinearLayout rail = TravelUi.column(this);
            rail.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            LinearLayout badge = TravelUi.column(this);
            badge.setGravity(android.view.Gravity.CENTER);
            badge.setBackground(TravelUi.glass(this, 16));
            badge.setPadding(dp(4), dp(8), dp(4), dp(8));
            badge.addView(TravelUi.text(this,
                DateFormat.format("M月", item.createdAt).toString(), 13, TravelUi.BLUE, true));
            badge.addView(TravelUi.text(this,
                DateFormat.format("d日", item.createdAt).toString(), 17, TravelUi.INK, true));
            rail.addView(badge, new LinearLayout.LayoutParams(dp(54), -2));
            if (position < entries.size() - 1) {
                View line = new View(this);
                line.setBackgroundColor(TravelUi.LINE);
                line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams lineSpace = new LinearLayout.LayoutParams(dp(2), 0, 1);
                lineSpace.topMargin = dp(6);
                rail.addView(line, lineSpace);
            }
            row.addView(rail, new LinearLayout.LayoutParams(dp(54), -1));

            LinearLayout card = TravelUi.card(this);
            card.setPadding(0, 0, 0, dp(16));
            card.setClipToOutline(true);
            // 自绘矢量封面（无外部版权素材），按行程标题选景；玻璃场景签压图采样封面。
            card.addView(GlassDetails.coverWithGlassChip(this, item.title, "", 84, 24, true));
            LinearLayout content = TravelUi.column(this);
            content.setPadding(dp(18), dp(14), dp(18), 0);
            card.addView(content);
            LinearLayout headline = new LinearLayout(this);
            headline.setGravity(android.view.Gravity.CENTER_VERTICAL);
            // The stored title is the headline (#368); the stop
            // order is the route summary below it, arrows between
            // structured stops only (#240). Both follow the saved
            // day layout the distance total below sums (#463): the
            // original order above a day-layout total described two
            // different routes on one card (#710). An unreadable
            // layout labels the original order instead.
            java.util.List<String> stopNames = null;
            if (item.route != null) {
                stopNames = new ArrayList<>();
                for (ItineraryRoute.Stop stop : item.route.stops()) stopNames.add(stop.name);
            }
            ItineraryDays cardLayout = dayLayouts.get(item.id);
            java.util.List<String> dayLabels = new ArrayList<>();
            java.util.List<java.util.List<String>> dayStopNames = new ArrayList<>();
            if (cardLayout != null && item.route != null) {
                for (ItineraryDays.Day day : cardLayout.days) {
                    dayLabels.add(day.name + (day.date == null ? ""
                        : " · " + ItineraryDays.dateLabel(day.date)));
                    java.util.List<String> names = new ArrayList<>();
                    for (String stopId : day.stopIds)
                        for (ItineraryRoute.Stop stop : item.route.stops())
                            if (stop.id.equals(stopId)) names.add(stop.name);
                    dayStopNames.add(names);
                }
            }
            Boolean cardScheduled = scheduled == null ? null
                : scheduled.contains(item.id);
            headline.addView(TravelUi.text(this,
                HistoryDetail.cardHeadline(item.title, stopNames,
                    dayLabels, dayStopNames),
                17, TravelUi.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
            android.widget.TextView chevron = TravelUi.text(this, "›", 22, TravelUi.SECONDARY, false);
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            headline.addView(chevron);
            content.addView(headline);
            String summary = HistoryDetail.cardSummary(item.title, stopNames,
                cardScheduled, dayLabels, dayStopNames);
            if (!summary.isEmpty()) {
                android.widget.TextView chain = TravelUi.text(this, summary,
                    13, TravelUi.BLUE, true);
                chain.setLineSpacing(0, 1.3f);
                LinearLayout.LayoutParams chainSpace = new LinearLayout.LayoutParams(-1, -2);
                chainSpace.topMargin = dp(4);
                content.addView(chain, chainSpace);
            }
            // Outside the current year the caption carries the year
            // (#671): same month/day/time in another year must be
            // distinguishable before opening or exporting this card.
            String time = DateFormat.format(HistoryDetail.datePattern(
                item.createdAt, System.currentTimeMillis(), "HH:mm"),
                item.createdAt).toString();
            android.widget.TextView caption = TravelUi.text(this,
                time + (item.demo ? "  ·  本地示例" : ""), 13, TravelUi.SECONDARY, false);
            LinearLayout.LayoutParams captionSpace = new LinearLayout.LayoutParams(-1, -2);
            captionSpace.topMargin = dp(4);
            content.addView(caption, captionSpace);
            if (item.route != null && item.route.stops().size() > 1) {
                // Only saved coordinates: straight-line sum over the
                // legs the saved day layout actually has (#463), never
                // cross-day original neighbours. An unreadable layout
                // is labelled unknown, not defaulted to the original
                // order. Provider durations are not stored here.
                boolean layoutUnknown = scheduled == null
                    || (scheduled.contains(item.id) && !dayLayouts.containsKey(item.id));
                String legsText = layoutUnknown
                    ? "共 " + item.route.stops().size()
                        + " 站 · 站间直线合计 —（分天状态未知，打开地图行程可查）"
                    : "共 " + item.route.stops().size() + " 站 · 站间直线合计约 "
                        + RouteEstimate.formatDistance(RouteEstimate.straightTotal(
                            item.route, dayLayouts.get(item.id)))
                        + " · 步行/驾车用时 —（打开地图行程可查）";
                android.widget.TextView legs = TravelUi.text(this, legsText,
                    13, TravelUi.SECONDARY, false);
                LinearLayout.LayoutParams legsSpace = new LinearLayout.LayoutParams(-1, -2);
                legsSpace.topMargin = dp(4);
                content.addView(legs, legsSpace);
            }
            card.setFocusable(true);
            LinearLayout actions = new LinearLayout(this);
            if (item.route != null) {
                Button edit = action("地图行程",
                    v -> startActivity(ItineraryRouteActivity.open(this, item.id)));
                Button days = action("分天安排",
                    v -> startActivity(ItineraryDaysActivity.open(this, item.id)));
                if (scheduled == null) {
                    edit.setText("地图行程（分天状态未知）");
                } else if (scheduled.contains(item.id)) {
                    // Day layout freezes route edits (DB trigger); keep a read-only map entry.
                    edit.setText("地图行程（只读）");
                }
                addAction(actions, edit);
                addAction(actions, days);
            }
            // Every card opens the independent detail page (#46); old text
            // records no longer squeeze into an AlertDialog.
            Boolean dayScheduled = scheduled == null ? null : scheduled.contains(item.id);
            card.setOnClickListener(v -> startActivity(
                ItineraryDetailActivity.open(this, item, legacy, dayScheduled)));
            if (!legacy) {
                Button export = action("导出行程文件", v -> prepareExport(item.id));
                export.setContentDescription(
                    "导出行程文件：" + item.title + "（" + time + "）");
                addAction(actions, export);
            }
            if (actions.getChildCount() > 0) {
                LinearLayout.LayoutParams actionsSpace = new LinearLayout.LayoutParams(-1, -2);
                actionsSpace.topMargin = dp(12);
                content.addView(actions, actionsSpace);
            }
            LinearLayout.LayoutParams cardSpace = new LinearLayout.LayoutParams(0, -2, 1);
            cardSpace.leftMargin = dp(12);
            row.addView(card, cardSpace);
            rowViews.add(row);
            rowIds.add(item.id);
            add(row, position == 0 ? 18 : 14);
        }
        if (older > 0) {
            Button more = new Button(this);
            more.setText("加载更早行程（还有 " + older + " 份）");
            more.setTextSize(13);
            TravelUi.soften(this, more, 0x8cd9ecec, TravelUi.BLUE, 16);
            more.setOnClickListener(v -> loadOlder());
            add(more, 14);
        } else if (older < 0) {
            // Count failed but the trips above read fine (#449), or a
            // page appended and its recount failed (#432): name the
            // unknown remainder and offer a recount via refresh --
            // which re-reads the expanded interval, appended trips
            // included -- instead of inventing a number or pretending
            // there is nothing older. A successful zero removes this.
            Button recount = new Button(this);
            recount.setText("更早行程数量未知，点按重试");
            recount.setTextSize(13);
            TravelUi.soften(this, recount, 0x8cd9ecec, TravelUi.BLUE, 16);
            recount.setOnClickListener(v -> refresh());
            add(recount, 14);
        }
        // Timeline rows rise in sequence; delay is capped inside enterStagger.
        TravelUi.enterStagger(list);
    }

    /**
     * Day layouts for the scheduled trips among {@code entries} (#463).
     * A trip whose layout cannot be read stays absent, which the card
     * renders as unknown rather than the original-order total. The
     * card shows no visit progress, so layouts are read without
     * visits (#713): a trip_visits failure alone must not hide a
     * readable layout's same-day distance.
     */
    private static java.util.Map<Long, ItineraryDays> readDayLayouts(
            DeviceItineraryStore store, Set<Long> scheduledIds,
            List<DeviceItineraryStore.Entry> entries) {
        java.util.Map<Long, ItineraryDays> layouts = new java.util.HashMap<>();
        if (scheduledIds == null || entries == null) return layouts;
        for (DeviceItineraryStore.Entry entry : entries) {
            if (!scheduledIds.contains(entry.id)) continue;
            try {
                ItineraryDayStore.State state = ItineraryDayStore.loadWithoutVisits(store, entry.id);
                if (state != null && state.days != null) layouts.put(entry.id, state.days);
            } catch (RuntimeException unreadable) {
                // Absent from the map: the card says unknown (#463).
            }
        }
        return layouts;
    }

    /** Appends the next older page; cursor paging keeps rows stable (issue #98). */
    private void loadOlder() {
        if (loadingOlder || shown == null || shown.isEmpty()) return;
        loadingOlder = true;
        List<DeviceItineraryStore.Entry> shownAtStart = shown;
        DeviceItineraryStore.Entry cursor = shownAtStart.get(shownAtStart.size() - 1);
        IO.execute(() -> {
            List<DeviceItineraryStore.Entry> page = null;
            // Unknown until the recount below actually reads it: if the
            // page appends but counting then fails, the pre-append count
            // must not pose as the remainder (#432).
            int olderRemaining = -1;
            Set<Long> layouts = scheduled;
            java.util.Map<Long, ItineraryDays> olderLayouts = null;
            if (legacy) {
                // Legacy paging stays inside the active account and
                // never touches the guest database (#351).
                try (AccountStore account = new AccountStore(this)) {
                    page = new ArrayList<>();
                    for (ItineraryEntry e : account.listItinerariesBefore(cursor.id))
                        page.add(new DeviceItineraryStore.Entry(e.id, e.title, e.preferences, e.snapshot, e.demo, e.createdAt));
                    olderRemaining = page.isEmpty() ? 0
                        : account.countItinerariesBefore(page.get(page.size() - 1).id);
                } catch (RuntimeException ignored) { /* Keep the page already shown. */ }
            } else try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                page = store.listBefore(cursor);
                // The count fails alone (#714, as in refresh #449):
                // the page already read must still get its day
                // layouts below, so only the remainder goes unknown.
                try {
                    olderRemaining = page.isEmpty() ? 0
                        : store.countOlderThan(page.get(page.size() - 1));
                } catch (RuntimeException countFailed) {
                    olderRemaining = -1;
                }
                try {
                    layouts = ItineraryDayStore.savedIds(store);
                    olderLayouts = readDayLayouts(store, layouts, page);
                } catch (RuntimeException unreadable) {
                    layouts = null;
                }
            } catch (RuntimeException ignored) { /* Keep the page already shown. */ }
            List<DeviceItineraryStore.Entry> older = page;
            int displayOlder = olderRemaining;
            Set<Long> knownSchedules = layouts;
            java.util.Map<Long, ItineraryDays> knownOlderLayouts = olderLayouts;
            runOnUiThread(() -> {
                loadingOlder = false;
                if (!active()) return;
                if (older == null) {
                    notifyUser("暂时无法读取更早的行程。");
                    return;
                }
                // A refresh meanwhile may have replaced the list
                // instance (#636): returning to this page queues one,
                // and the tap can land on the old list before it
                // renders. A new instance holding the same trips is
                // not a moved boundary, so validate the boundary
                // itself -- the cursor trip must still be the oldest
                // shown -- instead of dropping the fetched page on
                // reference inequality. If the boundary really moved
                // and the page is not already presented, say so
                // rather than discarding the accepted load silently.
                if (shown == null || shown.isEmpty()
                        || shown.get(shown.size() - 1).id != cursor.id
                        || shown.get(shown.size() - 1).createdAt != cursor.createdAt) {
                    java.util.Set<Long> presented = new java.util.HashSet<>();
                    if (shown != null)
                        for (DeviceItineraryStore.Entry e : shown) presented.add(e.id);
                    if (!older.isEmpty()
                            && !older.stream().allMatch(e -> presented.contains(e.id)))
                        notifyUser("列表已更新，请再点一次「加载更早行程」。");
                    return;
                }
                scheduled = knownSchedules;
                if (knownOlderLayouts != null) {
                    java.util.Map<Long, ItineraryDays> mergedLayouts =
                        new java.util.HashMap<>(dayLayouts);
                    mergedLayouts.putAll(knownOlderLayouts);
                    dayLayouts = mergedLayouts;
                }
                List<DeviceItineraryStore.Entry> merged = new ArrayList<>(shown);
                java.util.Set<Long> presented = new java.util.HashSet<>();
                for (DeviceItineraryStore.Entry e : merged) presented.add(e.id);
                for (DeviceItineraryStore.Entry e : older)
                    if (presented.add(e.id)) merged.add(e);
                render(merged, "还没有保存过行程。", displayOlder);
            });
        });
    }

    private Button action(String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13);
        TravelUi.soften(this, button, 0x8cd9ecec, TravelUi.BLUE, 16);
        button.setPadding(dp(6), dp(4), dp(6), dp(4));
        button.setOnClickListener(listener);
        return button;
    }

    private void addAction(LinearLayout actions, Button button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (actions.getChildCount() > 0) params.leftMargin = dp(8);
        actions.addView(button, params);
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
        pickerOpen = true;
        try { startActivityForResult(picker, PICK_IMPORT); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            pickerOpen = false;
            importingOrExporting = false;
            notifyUser("无法打开系统文件选择器。");
        }
    }

    private void prepareExport(long id) {
        if (legacy || importingOrExporting || pendingExport != null) return;
        preparingExport = HistoryPendingExport.begin(id);
        if (preparingExport == null) return;
        importingOrExporting = true;
        exportPreparationRunning = true;
        IO.execute(() -> {
            byte[] data = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                DeviceItineraryStore.Entry item = store.get(id);
                if (item != null && item.route == null) {
                    data = ItineraryExchange.encode(item.forExchange());
                } else if (item != null) {
                    // Read route, layout and visit marks as one state (#35)
                    // from a single SQLite snapshot (#234), so a concurrent
                    // edit cannot splice old layout with new visit marks:
                    // a saved layout travels in the version-3 file instead of
                    // refusing the export. An unparseable layout loads as
                    // null and the export is refused rather than dropping it.
                    ItineraryDayStore.State state = ItineraryDayStore.loadSnapshot(store, id);
                    if (state != null) {
                        data = ItineraryExchange.encode(state.entry.forExchange(state.visited,
                            state.stored == null ? null : state.days));
                    }
                }
            } catch (IOException | RuntimeException ignored) { /* Report without exposing saved text. */ }
            byte[] prepared = data;
            runOnUiThread(() -> {
                exportPreparationRunning = false;
                if (!active()) return;
                // A different transfer may have been adopted while preparing.
                importingOrExporting = adoptedTransfer != 0 || attachedHistoryImport != null;
                // Preparation finished here: the payload (or failure)
                // below is the saved state from now on, not the id.
                preparingExport = null;
                pendingExport = prepared;
                heldExportFailed = prepared == null;
                exportGate.prepared();
                showPreparedExport();
            });
        });
    }

    // A prepared handoff is not permission to start a second write
    // (#804). Keep it through pause and the previous transfer's outcome;
    // an import delivers its outcome separately after releasing its token.
    private void showPreparedExport() {
        if (!active() || !exportGate.held()) return;
        boolean awaitingImport = attachedHistoryImport != null && !attachedHistoryImport.isConsumed();
        if (!exportGate.consumeIfReady(pickerOpen || TRANSFER.inFlight() || awaitingImport)) return;
        if (pendingExport != null) launchExportPicker();
        else if (heldExportFailed) {
            heldExportFailed = false;
            notifyUser("不能导出此行程，原记录未更改。");
        }
    }

    private void launchExportPicker() {
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "旅行行程.json");
        pickerOpen = true;
        try { startActivityForResult(picker, PICK_EXPORT); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            pickerOpen = false;
            pendingExport = null;
            notifyUser("无法打开系统文件选择器。");
        }
    }

    @Override protected void onActivityResult(int request, int outcome, Intent result) {
        super.onActivityResult(request, outcome, result);
        if (legacy) return;
        pickerOpen = false;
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
        long transfer = TRANSFER.begin();
        // The outcome is retained across recreation (#450): rotating
        // while the file is read no longer swallows the result or
        // the error, and the import itself runs exactly once.
        HistoryPendingImport pending = new HistoryPendingImport();
        retainedHistoryImport = pending;
        attachedHistoryImport = pending;
        pending.attach(historyImportWakeup);
        IO.execute(() -> {
            HistoryPendingImport.Outcome outcome;
            ItineraryExchange.Trip trip = null;
            try {
                InputStream input = getContentResolver().openInputStream(file);
                // readAndClose (#474): a close() failure after the
                // complete, validated read does not abandon the
                // import; only a real read/parse failure lands here.
                trip = ItineraryExchange.readAndClose(input);
            } catch (ItineraryExchange.BadFile bad) {
                if (bad.problem == ItineraryExchange.Problem.VERSION)
                    outcome = HistoryPendingImport.Outcome.VERSION;
                else if (bad.problem == ItineraryExchange.Problem.TOO_LARGE)
                    outcome = HistoryPendingImport.Outcome.TOO_LARGE;
                else outcome = HistoryPendingImport.Outcome.BAD_FILE;
                completeImport(pending, transfer, outcome);
                return;
            } catch (IOException | RuntimeException failed) {
                completeImport(pending, transfer,
                    HistoryPendingImport.Outcome.FAILED);
                return;
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                store.importCopy(trip);
                outcome = HistoryPendingImport.Outcome.SUCCESS;
            } catch (RuntimeException failed) {
                // The file was fine; the local write was not (#474).
                outcome = HistoryPendingImport.Outcome.SAVE_FAILED;
            }
            completeImport(pending, transfer, outcome);
        });
    }

    /**
     * Settle one finished import (#616): release its shared
     * transfer occupation first, then record the retained outcome
     * that wakes the live page -- so the page that shows the
     * result, and any history page opened afterwards, can start
     * the next import/export. The import itself ran exactly once.
     */
    private void completeImport(HistoryPendingImport pending, long transfer,
            HistoryPendingImport.Outcome outcome) {
        TRANSFER.settle(transfer);
        pending.complete(outcome);
    }

    /**
     * Attach this page to the retained import outcome (#778), if
     * one is still unclaimed: reopening history after backing out
     * mid-import, or returning to a page that sat underneath the
     * importing one, receives that single run's result exactly
     * once. The file is never re-read and the trip never re-saved;
     * the shared transfer occupation still blocks concurrent
     * import/export while the run is in flight.
     */
    private void attachRetainedHistoryImport() {
        if (legacy) return;
        if (attachedHistoryImport != null) {
            // Another page may have taken over this import (#781).
            // Reclaim a live listener even if that page already left,
            // or give up this page's wait if it showed the result.
            if (attachedHistoryImport.attach(historyImportWakeup)) return;
            releaseHistoryImport();
        }
        if (retainedHistoryImport == null
                || retainedHistoryImport.isConsumed()) return;
        attachedHistoryImport = retainedHistoryImport;
        importingOrExporting = true;
        attachedHistoryImport.attach(historyImportWakeup);
    }

    /** Show the retained import outcome once, on whichever instance is alive. */
    private void deliverHistoryImportOutcome() {
        if (!active() || attachedHistoryImport == null) return;
        HistoryPendingImport.Outcome outcome = attachedHistoryImport.outcome();
        if (outcome == null || !attachedHistoryImport.tryConsume()) return;
        releaseHistoryImport();
        switch (outcome) {
            case SUCCESS:
                notifyUser("已导入为新的本机行程，原有记录未更改。");
                // An import keeps its original date (#200): reload
                // the date-ordered first page instead of refreshing
                // from the loaded-interval anchor, which would hide
                // a trip older than everything shown behind
                // 「加载更早行程」 even when the whole history fits
                // one page.
                shown = null;
                restoredOldestId = -1;
                refresh();
                break;
            case VERSION:
                notifyUser("此文件有不支持的格式版本，未导入。");
                break;
            case TOO_LARGE:
                notifyUser("文件超过 96 KB，未导入。");
                break;
            case BAD_FILE:
                notifyUser("文件不是有效的行程，未导入。");
                break;
            case SAVE_FAILED:
                notifyUser("文件已读取，但无法保存到本机，未导入。请检查存储后重试。");
                break;
            default:
                notifyUser("暂时无法读取该文件，未导入。请重试原文件。");
                break;
        }
    }

    /** Release this import only, not a newer transfer or this page's own picker/export. */
    private void releaseHistoryImport() {
        if (retainedHistoryImport == attachedHistoryImport)
            retainedHistoryImport = null;
        attachedHistoryImport = null;
        adoptedTransfer = TRANSFER.activeToken();
        importingOrExporting = adoptedTransfer != 0 || pickerOpen || exportPreparationRunning;
        if (!importingOrExporting && preparingExport != null)
            prepareExport(preparingExport.tripId);
    }

    private void writeExport(Uri file, byte[] payload) {
        importingOrExporting = true;
        long transfer = TRANSFER.begin();
        IO.execute(() -> {
            String status;
            try (OutputStream out = getContentResolver().openOutputStream(file, "wt")) {
                if (out == null) throw new IOException("Destination unavailable");
                out.write(payload);
                status = "整份行程已导出。";
            } catch (IOException | RuntimeException failed) {
                status = "导出未完成，目标文件可能不完整。";
            }
            finishTransfer(transfer, status, false);
        });
    }

    private void finishTransfer(long transfer, String status, boolean reload) {
        // Publish through the mailbox (#424): if rotation destroyed
        // this instance mid-write, the restored page still receives
        // the real outcome (e.g. the incomplete-file warning)
        // instead of silence. The write is never repeated.
        runOnUiThread(() -> TRANSFER.publish(transfer, status, reload));
    }

    /**
     * Release this page's copy of an adopted transfer occupation
     * once that transfer has settled (#635). The import outcome
     * itself goes to the page that started it; a page that merely
     * waited must still get its import/export entries back. Only
     * the adopted occupation is released: a still-running adopted
     * transfer keeps blocking, a newer transfer's occupation is
     * adopted in its place, and this page's own import outcome,
     * open picker and preparing export are never cleared here.
     */
    private void releaseAdoptedTransfer(long token) {
        if (token == 0 || adoptedTransfer == 0) return;
        long active = TRANSFER.activeToken();
        if (active == adoptedTransfer) return; // still running
        if (active != 0) {
            adoptedTransfer = active;
            importingOrExporting = true;
            return;
        }
        adoptedTransfer = 0;
        if (attachedHistoryImport != null || pickerOpen) return;
        if (preparingExport != null) {
            if (exportPreparationRunning) return;
            // Preparation was confirmed but never started because
            // the adopted occupation blocked it in onCreate; now
            // that the occupation is gone, start it rather than
            // dropping the confirmed export.
            importingOrExporting = false;
            prepareExport(preparingExport.tripId);
            return;
        }
        importingOrExporting = false;
    }

    private void deliverTransfer(String status, boolean reload) {
        // If this page adopted an occupation, onSettled releases
        // exactly that token right after this outcome; clearing
        // here could reopen the entries over a different, still
        // running transfer. With no adoption this outcome is the
        // page's own and releases it as before.
        if (adoptedTransfer == 0) importingOrExporting = false;
        notifyUser(status);
        if (reload) {
            // An import keeps its original date (#200): reload the
            // date-ordered first page instead of refreshing from the
            // loaded-interval anchor, which would hide a trip older
            // than everything shown behind 「加载更早行程」 even when
            // the whole history fits one page.
            shown = null;
            restoredOldestId = -1;
            restoredAnchor = HistoryScrollAnchor.none();
            refresh();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (pendingExport != null) state.putByteArray(PENDING_EXPORT, pendingExport);
        if (preparingExport != null) state.putLong(PREPARING_EXPORT, preparingExport.tripId);
        // Held = prepared but not yet launched; a picker already
        // showing is not held, its result clears the payload instead.
        state.putBoolean(HELD_EXPORT, exportGate.held());
        state.putBoolean(HELD_EXPORT_FAILED, heldExportFailed);
        if (attachedHistoryImport != null && !attachedHistoryImport.isConsumed())
            state.putBoolean(PENDING_HISTORY_IMPORT, true);
        {
            // Keep the expanded range across recreation (#239, legacy
            // #351): save the
            // oldest loaded trip as the boundary; before the first
            // refresh lands, re-save the restored boundary untouched.
            List<DeviceItineraryStore.Entry> loaded = shown;
            if (loaded != null && !loaded.isEmpty()) {
                DeviceItineraryStore.Entry oldest = loaded.get(loaded.size() - 1);
                state.putLong(LOADED_OLDEST_ID, oldest.id);
                state.putLong(LOADED_OLDEST_CREATED_AT, oldest.createdAt);
            } else if (restoredOldestId >= 0) {
                state.putLong(LOADED_OLDEST_ID, restoredOldestId);
                state.putLong(LOADED_OLDEST_CREATED_AT, restoredOldestCreatedAt);
            }
        }
        // Keep the visible record across recreation (#488), not only
        // the loaded range. Before the first refresh lands,
        // captureAnchor re-saves the restored anchor untouched.
        HistoryScrollAnchor anchor = captureAnchor();
        state.putLong(ANCHOR_ID, anchor.tripId);
        state.putInt(ANCHOR_INDEX, anchor.index);
        state.putInt(ANCHOR_OFFSET, anchor.offset);
        super.onSaveInstanceState(state);
    }

    private boolean active() { return !isFinishing() && !isDestroyed(); }
    private void notifyUser(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
