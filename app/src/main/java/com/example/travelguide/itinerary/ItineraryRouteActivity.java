package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.places.SavedPlaceLinks;
import com.example.travelguide.ui.TravelUi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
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
    private static final String ROADS_OWNER = "draft_editor_road_owner";
    private static final String ROADS_TICKET = "draft_editor_road_ticket";
    private static final String VISIT_STOP = "route_pending_visit_stop";
    private static final String VISIT_MARK = "route_pending_visit_mark";
    private static final String VISIT_ROUTE = "route_pending_visit_route";
    private static final String SHEET_COLLAPSED = "route_sheet_collapsed";
    // Visit writes run on one queue shared across recreation (#367):
    // a restored page's replay stays ordered behind the destroyed
    // page's original write, and a later opposite mark behind both,
    // so no stale write can land last and flip the final progress.
    private static final ExecutorService VISIT_IO = Executors.newSingleThreadExecutor();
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
    // A failed visit write's retry notice (#802): page state, not a
    // one-off label, so an unrelated re-render (a late road result)
    // cannot erase it. Cleared when the next visit attempt starts
    // and when a visit write settles successfully.
    private String visitFailureNotice;
    // Accepted visit write whose result this page has not seen yet;
    // carried through recreation so the restored page can replay it
    // instead of trusting a read from before it committed (#367).
    private ItineraryVisitProgress.PendingVisit pendingVisit;
    // Unsaved-edit restore received at recreation (#553): the record
    // identity (ORIGINAL routeJson) and the draft, held until the
    // async read can judge them against the stored version. Without
    // this, rotating again before the read lands dropped both --
    // dirty() is false while entry/route are still null -- and the
    // edit vanished silently.
    private String pendingOriginal;
    private String pendingDraft;
    // A held restore pair (#614) is being re-read, or has already
    // used its automatic re-reads: rotation and returning to the
    // page still re-judge it, a persistent fault does not spin.
    private boolean loadingRoute;
    private int scheduleRereads;
    // Stops in saved day-schedule order when a layout exists; the next
    // stop follows this order, not the original route order (#164).
    private java.util.List<ItineraryRoute.Stop> scheduleOrder;
    // Saved day layout itself: road-query legs pair same-day neighbours
    // only (#195). Null when unscheduled, or when a layout exists but
    // could not be read (then no leg is offered rather than cross-day).
    private ItineraryDays scheduleDays;
    // Trusted provider durations per directed leg from this draft or
    // the explicit query panel; absent legs show "—", never an estimate.
    private final Map<String, RouteEstimate.Result> legWalk = new HashMap<>();
    private final Map<String, RouteEstimate.Result> legDrive = new HashMap<>();
    private final Set<String> queryingLegs = new java.util.HashSet<>();
    private long id;
    private boolean saving;
    // A saved day layout freezes route_json (DB trigger); the page must enter
    // read-only instead of offering edits that can never be saved (issue #96).
    private boolean readOnly;
    // The day-layout flag itself could not be read (#426): read-only
    // fail-closed, but no saved layout may be claimed.
    private boolean scheduleUnknown;
    // A visit can prove that even the displayed stop coordinates are stale.
    private boolean routeReplaced;
    private boolean rowsEntered;
    private boolean sheetCollapsed;
    // Sheet geometry for the collapsed cap (#833): the stage the
    // sheet floats in, its top margin and the desired offset.
    private android.widget.FrameLayout sheetStage;
    private int sheetTopMarginPx;
    private int desiredCollapsedPx;
    // Only the latest 替换 request may show its picker (#360): tapping
    // two stops before the saved-places read returns used to stack
    // two dialogs, and the stale one resurfaced tappable but inert.
    private int replacementRequest;
    private AlertDialog replacementPicker;

    public static Intent open(Activity host, long id) {
        return new Intent(host, ItineraryRouteActivity.class).putExtra(ID, id);
    }

    static Intent editDraft(Activity host, ItineraryRoute draft, String revision) {
        return editDraft(host, draft, revision, null);
    }

    static Intent editDraft(Activity host, ItineraryRoute draft, String revision,
            DraftEditorRoads evidence) {
        Intent open = new Intent(host, ItineraryRouteActivity.class)
            .putExtra(DRAFT, draft.toJson()).putExtra(REVISION, revision);
        DraftEditorRoads.Ticket ticket = evidence == null ? null : evidence.offer(draft, revision);
        if (ticket != null) open.putExtra(ROADS_OWNER, ticket.owner()).putExtra(ROADS_TICKET, ticket.key());
        return open;
    }

    static ItineraryRoute readDraftResult(Intent result, String expectedRevision) {
        if (result == null || expectedRevision == null
                || !expectedRevision.equals(result.getStringExtra(REVISION))) return null;
        return ItineraryRoute.parse(result.getStringExtra(DRAFT));
    }

    /**
     * Collapsed translation that keeps the whole handle inside the
     * stage (#833): sheet top margin + offset + handle bottom
     * (2dp padding + 28dp handle) must not pass the stage height.
     * Before first layout (height 0) the desired offset stands and
     * the layout listener re-caps it; a stage too short for any
     * collapse returns 0, leaving the handle visible expanded.
     */
    private int collapsedOffsetPx() {
        if (sheetStage == null || sheetStage.getHeight() <= 0)
            return desiredCollapsedPx;
        int room = sheetStage.getHeight() - sheetTopMarginPx - dp(30);
        return Math.min(desiredCollapsedPx, Math.max(0, room));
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
        // Stage: map on top, white sheet floating up over its lower edge.
        FrameLayout stage = new FrameLayout(this);
        sheetStage = stage;
        map = new ItineraryRouteMap(this, state);
        boolean landscape = getResources().getConfiguration().orientation
            == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        map.addTo(stage, landscape ? 220 : 340);
        // Glass title bar sampling the map beneath it.
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(10), dp(18), dp(10));
        bar.addView(TravelUi.backButton(this, false, this::onBackPressed));
        bar.addView(TravelUi.heading(this, originalDraft == null ? "地图行程" : "地图草案", 28),
            new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout.LayoutParams barSpace = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        barSpace.setMargins(dp(16), dp(12), dp(16), 0);
        View barWrap = TravelUi.glassWrap(this, map, bar, 26);
        stage.addView(barWrap, barSpace);

        LinearLayout sheet = TravelUi.column(this);
        sheet.setBackground(TravelUi.glass(this, 28));
        sheet.setElevation(dp(8));
        sheet.setPadding(dp(18), dp(2), dp(18), dp(14));
        // Full-width 28dp grab row (the 44x5 pill alone is too small to drag);
        // tapping it toggles the same two snaps for non-gesture users.
        android.widget.FrameLayout handle = new android.widget.FrameLayout(this);
        handle.setContentDescription("拖动展开或收起行程面板");
        handle.setClickable(true);
        handle.setFocusable(true);
        View pill = new View(this);
        pill.setBackground(TravelUi.fill(TravelUi.LINE, dp(3)));
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        handle.addView(pill, new android.widget.FrameLayout.LayoutParams(
            dp(44), dp(5), Gravity.CENTER));
        sheet.addView(handle, new LinearLayout.LayoutParams(-1, dp(28)));
        // Two snaps like the preview: expanded 0 / collapsed 196dp
        // (120dp in landscape), capped by the stage height so a low
        // window never pushes the handle off stage (#833).
        // Reveal is never applied to the sheet itself: its translationY
        // belongs to the drag/snap system.
        desiredCollapsedPx = dp(landscape ? 120 : 196);
        sheetTopMarginPx = dp(landscape ? 190 : 300);
        // Recreation of the same trip keeps the sheet choice the
        // user last made (#711), re-applied at this orientation's
        // collapsed offset below -- never the old pixel translation.
        // A fresh open has no saved state and starts expanded.
        sheetCollapsed = state != null && state.getBoolean(SHEET_COLLAPSED);
        TravelUi.makeSheetDraggable(sheet, handle,
            (index, offsetPx) -> sheetCollapsed = offsetPx != 0,
            () -> new int[]{0, collapsedOffsetPx()});
        handle.setOnClickListener(v -> {
            int target = sheetCollapsed ? 0 : collapsedOffsetPx();
            sheetCollapsed = !sheetCollapsed;
            if (TravelUi.animationsEnabled(this)) {
                sheet.animate().translationY(target)
                    .setDuration(TravelUi.SHEET_SNAP_MS)
                    .setInterpolator(TravelUi.SPRING).start();
            } else {
                sheet.setTranslationY(target);
            }
        });
        sheet.setTranslationY(sheetCollapsed ? collapsedOffsetPx() : 0);
        // A stage that shrinks under a collapsed sheet (split
        // screen, low landscape) re-caps the offset so the handle
        // stays reachable (#833); expanded sheets are untouched.
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (sheetCollapsed && b - t != ob - ot)
                sheet.setTranslationY(sheetCollapsed ? collapsedOffsetPx() : 0);
        });
        LinearLayout body = TravelUi.column(this);
        body.setPadding(0, 0, 0, dp(8));
        status = TravelUi.text(this, "正在读取本机行程…", 13, TravelUi.SECONDARY, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        progressStatus = TravelUi.text(this, "", 13, TravelUi.BLUE, true);
        progressStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        progressStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressSpace = new LinearLayout.LayoutParams(-1, -2);
        progressSpace.topMargin = dp(6);
        body.addView(progressStatus, progressSpace);
        estimate = new ItineraryEstimatePanel(this, body, new ItineraryEstimatePanel.RoadListener() {
            @Override public void onRouteQuery(RouteEstimate.Segment segment) {
                map.onRouteQuery(segment);
                String key = legKey(segment.from(), segment.to());
                queryingLegs.add(key);
                legWalk.remove(key);
                legDrive.remove(key);
                // A draft holds only the route, no history entry
                // (#706): its timeline must still show 查询中 and
                // the queried durations, so any route on screen
                // re-renders, not only a loaded history trip.
                if (route != null) render();
            }
            @Override public void onRoadResult(RouteEstimate.Segment segment,
                    RouteEstimate.Mode mode, RouteEstimate.Result result) {
                map.onRoadResult(segment, mode, result);
                String key = legKey(segment.from(), segment.to());
                (mode == RouteEstimate.Mode.WALK ? legWalk : legDrive).put(key, result);
                if (legWalk.containsKey(key) && legDrive.containsKey(key)) queryingLegs.remove(key);
                if (route != null) render();
            }
            @Override public void onInvalidate() {
                map.onInvalidate();
                legWalk.clear();
                legDrive.clear();
                queryingLegs.clear();
            }
        });
        rows = TravelUi.column(this);
        body.addView(rows);
        showOriginal = button("查看原始安排", v -> showOriginal());
        showOriginal.setVisibility(originalDraft == null ? View.VISIBLE : View.GONE);
        showOriginal.setEnabled(false);
        LinearLayout.LayoutParams originalSpace = new LinearLayout.LayoutParams(-1, -2);
        originalSpace.topMargin = dp(16);
        body.addView(showOriginal, originalSpace);
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(body);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout.LayoutParams sheetSpace = new FrameLayout.LayoutParams(-1, -1, Gravity.BOTTOM);
        sheetSpace.topMargin = sheetTopMarginPx;
        sheetSpace.leftMargin = dp(10);
        sheetSpace.rightMargin = dp(10);
        stage.addView(sheet, sheetSpace);
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        // Bottom glass action bar over the page gradient.
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(dp(8), dp(8), dp(8), dp(8));
        nextStop = button("规划去下一站", v -> {
            if (saving || dirty() || visited == null) return;
            java.util.List<ItineraryRoute.Stop> order = progressOrder();
            if (order == null) return;
            ItineraryRoute.Stop next = new ItineraryVisitProgress(order, visited).next;
            if (next != null) chooseDirections(next);
        });
        nextStop.setVisibility(View.GONE);
        TravelUi.soften(this, nextStop, 0x8cd9ecec, TravelUi.BLUE, 16);
        LinearLayout.LayoutParams nextSpace = new LinearLayout.LayoutParams(0, -2, 1);
        nextSpace.rightMargin = dp(8);
        actions.addView(nextStop, nextSpace);
        save = button(originalDraft == null ? "保存顺序和地点" : "应用修改", v -> save());
        save.setEnabled(false);
        TravelUi.soften(this, save, TravelUi.BLUE, TravelUi.WHITE, 16);
        actions.addView(save, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams actionsSpace = new LinearLayout.LayoutParams(-1, -2);
        actionsSpace.setMargins(dp(16), dp(8), dp(16), dp(10));
        View actionsWrap = TravelUi.glassWrap(this, null, actions, 26);
        root.addView(actionsWrap, actionsSpace);
        setContentView(root);
        TravelUi.reveal(barWrap);
        TravelUi.reveal(actionsWrap, TravelUi.STAGGER_STEP_MS);

        if (originalDraft == null && state != null
                && state.getString(VISIT_STOP) != null
                && state.getString(VISIT_ROUTE) != null) {
            pendingVisit = new ItineraryVisitProgress.PendingVisit(
                state.getString(VISIT_STOP), state.getBoolean(VISIT_MARK),
                state.getString(VISIT_ROUTE));
        }
        if (originalDraft == null && state != null) {
            pendingOriginal = state.getString(ORIGINAL);
            pendingDraft = state.getString(DRAFT);
        }
        if (originalDraft == null) load(state);
        else {
            ItineraryRoute edited = state == null ? null : ItineraryRoute.parse(state.getString(DRAFT));
            route = edited == null ? originalDraft : edited;
            DraftEditorRoads evidence = DraftEditorRoads.receive(getIntent().getStringExtra(ROADS_OWNER),
                getIntent().getStringExtra(ROADS_TICKET), originalDraft, revision);
            List<DraftEditorRoads.Road> incoming = evidence == null ? List.of() : evidence.surviving(route);
            for (DraftEditorRoads.Road road : incoming) {
                String key = legKey(road.segment().from(), road.segment().to());
                (road.mode() == RouteEstimate.Mode.WALK ? legWalk : legDrive).put(key, road.result());
            }
            render();
            // Register the actual legs with the map first; carrying a
            // confirmed road draws it but cannot start a provider call.
            for (DraftEditorRoads.Road road : incoming)
                map.onRoadResult(road.segment(), road.mode(), road.result());
        }
    }

    /**
     * Order the next stop is picked in: saved day schedule, else route
     * order. Null when a layout exists but could not be read back —
     * progress is then unknown and no next stop is offered, rather
     * than falling back to a possibly cross-day route order (#224).
     * {@code readOnly} carries the fail-closed scheduled flag.
     */
    private java.util.List<ItineraryRoute.Stop> progressOrder() {
        return ItineraryVisitProgress.order(readOnly, scheduleOrder,
            entry == null ? null : entry.route.stops());
    }

    private void load(Bundle state) {
        if (loadingRoute) return;
        loadingRoute = true;
        io.execute(() -> {
            DeviceItineraryStore.Entry found = null;
            Set<String> read = null;
            java.util.List<ItineraryRoute.Stop> order = null;
            ItineraryDays layoutDays = null;
            // Fail closed: if the day-layout check itself fails, do not offer
            // edits the trigger may reject; map/directions/visits still work.
            // Null keeps "unknown" distinct from a confirmed layout
            // (#426): the status must not claim one was saved.
            Boolean scheduled = null;
            // A read failure before the trip itself is in hand is not a
            // route-less record (#353): its coordinates may be intact.
            boolean readFailed = false;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                found = store.get(id);
                if (found != null && found.route != null) {
                    // Route, day order and visit marks from ONE
                    // snapshot (#458): reading visits first and the
                    // layout second spliced a newer order with older
                    // progress when a write landed between them, and
                    // the next stop pointed back at a visited place.
                    ItineraryDayStore.State layout = null;
                    try {
                        layout = ItineraryDayStore.loadSnapshot(store, id);
                    } catch (RuntimeException unreadable) {
                        layout = null;
                    }
                    if (layout != null) {
                        found = layout.entry;
                        read = layout.visited;
                        scheduled = layout.stored != null;
                        if (scheduled) {
                            // The next stop follows the saved day
                            // order (#164), judged against the same
                            // snapshot's marks.
                            order = layout.days.orderedStops(found.route);
                            layoutDays = layout.days;
                        }
                    } else {
                        // No consistent state: progress stays unknown
                        // and no next stop is offered (#458), rather
                        // than judging stale marks against a newer
                        // order. The layout alone may still be shown
                        // for its labels and same-day distances
                        // (#473); if even that cannot be read the
                        // schedule stays unknown (#426) and editing
                        // remains frozen without claiming a layout.
                        read = null;
                        scheduled = null;
                        try {
                            ItineraryDayStore.State degraded =
                                ItineraryDayStore.loadWithoutVisits(store, id);
                            if (degraded != null && degraded.stored != null) {
                                found = degraded.entry;
                                scheduled = true;
                                order = degraded.days.orderedStops(found.route);
                                layoutDays = degraded.days;
                            } else if (degraded != null) {
                                found = degraded.entry;
                                scheduled = false;
                            }
                        } catch (RuntimeException unreadable) {
                            /* Schedule unknown: fail closed above. */
                        }
                    }
                }
            } catch (RuntimeException failed) {
                /* Do not present unknown progress as empty. */
                readFailed = found == null;
            }
            DeviceItineraryStore.Entry result = found;
            boolean loadFailed = readFailed;
            Set<String> progress = read;
            java.util.List<ItineraryRoute.Stop> schedule = order;
            ItineraryDays days = layoutDays;
            HistoryRouteLoad.Schedule scheduleState =
                HistoryRouteLoad.schedule(scheduled);
            boolean frozen = scheduleState != HistoryRouteLoad.Schedule.UNSCHEDULED;
            boolean unknownSchedule =
                scheduleState == HistoryRouteLoad.Schedule.UNKNOWN;
            runOnUiThread(() -> {
                loadingRoute = false;
                if (!active()) return;
                HistoryRouteLoad.Outcome outcome = HistoryRouteLoad.decide(
                    loadFailed, result != null && result.route != null);
                if (outcome != HistoryRouteLoad.Outcome.SHOW_ROUTE) {
                    map.setVisibility(android.view.View.GONE);
                    status.setText(HistoryRouteLoad.message(outcome));
                    return;
                }
                boolean sameVersion = entry != null && result.routeJson.equals(entry.routeJson);
                entry = result;
                route = result.route;
                visited = progress;
                scheduleOrder = schedule;
                scheduleDays = days;
                readOnly = frozen;
                scheduleUnknown = unknownSchedule;
                routeReplaced = false;
                boolean restoredSaved = false;
                boolean draftDropped = false;
                boolean draftHeld = false;
                ItineraryRoute parsedDraft = ItineraryRoute.parse(pendingDraft);
                switch (HistoryRouteLoad.draftRestore(scheduleState,
                        entry.routeJson, pendingOriginal, pendingDraft,
                        parsedDraft != null)) {
                    case RESTORE:
                        route = parsedDraft;
                        break;
                    case ALREADY_SAVED:
                        // The save that was in flight across recreation
                        // landed before this page read the record
                        // (#254): the restored draft is already the
                        // stored route, present it saved.
                        restoredSaved = true;
                        break;
                    case HOLD_UNKNOWN:
                        // The version is unchanged but the day-schedule
                        // state could not be read (#614): unknown is
                        // not a conflict. Keep the map read-only and
                        // hold the pair for a re-read instead of
                        // dropping the edit with a conflict notice.
                        draftHeld = true;
                        break;
                    case COMPARE_SCHEDULED:
                        // Keep the original/draft pair for comparison only.
                        // The map and day order still come from this read.
                        draftHeld = true;
                        break;
                    case DROP_CONFLICT:
                        // The stored record moved on since
                        // the edit was made (#553): never write the
                        // stale draft over it, and say the edit was
                        // not restored instead of silently reverting
                        // to the old stops.
                        draftDropped = true;
                        break;
                    default:
                        break;
                }
                if (!draftHeld) {
                    pendingOriginal = null;
                    pendingDraft = null;
                    scheduleRereads = 0;
                }
                showOriginal.setEnabled(true);
                render(sameVersion);
                // An earlier read may have hidden the whole map (#842).
                // Reveal it only after drawing this read's route or restored draft.
                map.setVisibility(View.VISIBLE);
                if (restoredSaved)
                    status.setText("已保存。原始安排时间不会随手动编辑更新。");
                else if (draftDropped)
                    status.setText("行程已变更，未保存的修改未恢复。");
                replayPendingVisit();
                if (draftHeld && unknownSchedule && scheduleRereads < 3) {
                    // Bounded automatic re-read (#614): a transient
                    // schedule fault recovers on its own and the
                    // held draft is then restored or truly judged;
                    // a persistent fault stops here and waits for
                    // rotation or returning to the page.
                    scheduleRereads++;
                    rows.postDelayed(() -> {
                        if (active() && scheduleUnknown
                                && pendingDraft != null && !saving)
                            load(null);
                    }, 1500);
                }
            });
        });
    }

    private void render() {
        render(false);
    }

    private void render(boolean sameVersionReload) {
        boolean dirty = dirty();
        status.setText(originalDraft != null ? "未保存。可调整顺序，或从本机收藏替换一站。"
            : comparingDraft() ? "另一页已保存分天安排，本次修改未保存。地图显示已保存的行程。"
            : scheduleUnknown ? HistoryRouteLoad.scheduleMessage(
                HistoryRouteLoad.Schedule.UNKNOWN)
            : readOnly ? HistoryRouteLoad.scheduleMessage(
                HistoryRouteLoad.Schedule.SCHEDULED)
            : dirty || entry.routeEdited ? "原始安排时间不会随手动编辑更新。" : "可调整顺序或从本机收藏替换一站。");
        save.setVisibility(readOnly ? View.GONE : View.VISIBLE);
        save.setEnabled(dirty && !saving && !readOnly);
        java.util.List<ItineraryRoute.Stop> order = progressOrder();
        ItineraryVisitProgress progress = visited == null || order == null ? null
            : new ItineraryVisitProgress(order, visited);
        if (originalDraft == null) renderProgress(progress, dirty);
        rows.removeAllViews();
        // One leg list for the timeline, the query panel and the map:
        // same-day neighbours with a saved layout, and no leg at all when
        // the layout is unreadable instead of falling back to cross-day
        // original pairs (#195, #210, #222).
        java.util.List<RouteEstimate.Segment> roadLegs = readOnly && scheduleDays == null
            ? java.util.List.of() : RouteEstimate.segments(route, scheduleDays);
        java.util.Map<String, RouteEstimate.Segment> timelineLegs =
            RouteEstimate.timelineLegs(roadLegs);
        // 查询中/result marks belong to legs still on offer (#568):
        // a leg the edit changed drops its mark at once instead of
        // waiting on a cancelled query, and changing back later
        // cannot resurrect a stale mark or an old leg's duration.
        // Surviving legs keep theirs while their query continues.
        java.util.Set<String> currentLegKeys = new java.util.HashSet<>();
        for (RouteEstimate.Segment leg : roadLegs)
            currentLegKeys.add(legKey(leg.from(), leg.to()));
        queryingLegs.retainAll(currentLegKeys);
        legWalk.keySet().retainAll(currentLegKeys);
        legDrive.keySet().retainAll(currentLegKeys);
        // One label set for pins and timeline nodes (#356): under a
        // saved layout it follows the days, not the original route
        // order the rows happen to list in; an unreadable layout
        // claims no number.
        java.util.Map<String, String> labels = ItineraryDays.stopLabels(
            route, scheduleDays,
            originalDraft == null && readOnly && scheduleDays == null);
        // Vertical stop timeline inside the sheet: node + connector per stop.
        // Rows follow the saved days (#423), grouping same-day stops
        // so each leg arrow points at the row below it; edit controls
        // still address the stop by its original route index.
        java.util.List<ItineraryRoute.Stop> displayStops =
            ItineraryDays.timelineOrder(route, scheduleDays);
        for (int i = 0; i < displayStops.size(); i++) {
            ItineraryRoute.Stop stop = displayStops.get(i);
            int routeIndex = 0;
            while (!route.stops().get(routeIndex).id.equals(stop.id)) routeIndex++;
            final int index = routeIndex;
            if (scheduleDays != null && scheduleDays.days.size() > 1
                    && (i == 0 || scheduleDays.dayOf(displayStops.get(i - 1).id)
                        != scheduleDays.dayOf(stop.id))) {
                ItineraryDays.Day day = scheduleDays.days.get(scheduleDays.dayOf(stop.id));
                TextView dayTitle = TravelUi.text(this,
                    day.date == null ? day.name
                        : day.name + " · " + ItineraryDays.dateLabel(day.date),
                    14, TravelUi.BLUE, true);
                LinearLayout.LayoutParams daySpace =
                    new LinearLayout.LayoutParams(-1, -2);
                daySpace.topMargin = dp(i == 0 ? 16 : 4);
                daySpace.bottomMargin = dp(10);
                rows.addView(dayTitle, daySpace);
            }
            boolean marked = progress != null && progress.hasVisited(stop.id);
            LinearLayout item = new LinearLayout(this);
            LinearLayout rail = TravelUi.column(this);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            String label = labels.getOrDefault(stop.id, "?");
            TextView node = TravelUi.text(this, marked && !dirty ? "✓" : label,
                label.length() > 1 ? 11 : 13,
                marked && !dirty ? TravelUi.WHITE : TravelUi.BLUE, true);
            node.setGravity(Gravity.CENTER);
            node.setBackground(TravelUi.fill(
                marked && !dirty ? TravelUi.BLUE : 0x99d9ecec, dp(14)));
            node.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            rail.addView(node, new LinearLayout.LayoutParams(dp(28), dp(28)));
            if (i < displayStops.size() - 1 && ItineraryDays.connectorAfter(
                    scheduleDays, stop.id, displayStops.get(i + 1).id)) {
                View line = new View(this);
                line.setBackgroundColor(TravelUi.LINE);
                line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams lineSpace = new LinearLayout.LayoutParams(dp(2), 0, 1);
                lineSpace.topMargin = dp(4);
                rail.addView(line, lineSpace);
            }
            item.addView(rail, new LinearLayout.LayoutParams(dp(28), -1));

            LinearLayout content = TravelUi.column(this);
            LinearLayout heading = new LinearLayout(this);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(TravelUi.text(this, label + ". " + stop.name + (marked && !dirty ? " · 已到访" : ""),
                17, TravelUi.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
            if (progress != null && !dirty) {
                Button visit = button(marked ? "撤销到访" : "标记到访", v -> markVisit(stop, !marked));
                visit.setTextSize(13);
                visit.setContentDescription((marked ? "撤销到访 " : "标记到访 ") + stop.name);
                visit.setEnabled(!saving);
                heading.addView(visit);
            }
            content.addView(heading);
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
            directions.setEnabled(!saving && !comparingDraft());
            // Read-only (saved day layout): directions only, no edit controls.
            Button[] actions = readOnly ? new Button[]{directions}
                : originalDraft == null
                ? new Button[]{up, down, replace, directions} : new Button[]{up, down, replace};
            for (Button control : actions) {
                control.setTextSize(13);
                LinearLayout.LayoutParams controlSpace = new LinearLayout.LayoutParams(0, -2, 1);
                if (controls.getChildCount() > 0) controlSpace.leftMargin = dp(6);
                controls.addView(control, controlSpace);
            }
            LinearLayout.LayoutParams controlsSpace = new LinearLayout.LayoutParams(-1, -2);
            controlsSpace.topMargin = dp(8);
            if (!routeReplaced) content.addView(controls, controlsSpace);
            RouteEstimate.Segment timelineLeg = timelineLegs.get(stop.id);
            if (timelineLeg != null) {
                // Distance from saved coordinates (straight line, labelled);
                // durations only from the provider query, otherwise "—".
                // The successor is the same-day next stop, never the
                // original route neighbour across a day boundary (#222).
                ItineraryRoute.Stop next = timelineLeg.to();
                String key = legKey(stop, next);
                TextView leg = TravelUi.text(this,
                    "↓ 到" + next.name + " · 直线约 " + RouteEstimate.formatDistance(
                        RouteEstimate.straightMeters(stop, next))
                        + " · 步行 " + legDuration(legWalk, key)
                        + " · 驾车 " + legDuration(legDrive, key),
                    13, TravelUi.SECONDARY, false);
                leg.setBackground(TravelUi.glass(this, 12));
                leg.setPadding(dp(10), dp(6), dp(10), dp(6));
                LinearLayout.LayoutParams legSpace = new LinearLayout.LayoutParams(-2, -2);
                legSpace.topMargin = dp(10);
                content.addView(leg, legSpace);
            }
            LinearLayout.LayoutParams contentSpace = new LinearLayout.LayoutParams(0, -2, 1);
            contentSpace.leftMargin = dp(12);
            contentSpace.bottomMargin = dp(16);
            item.addView(content, contentSpace);
            LinearLayout.LayoutParams itemSpace = new LinearLayout.LayoutParams(-1, -2);
            itemSpace.topMargin = dp(i == 0 ? 16 : 0);
            rows.addView(item, itemSpace);
        }
        map.show(route, roadLegs, labels, sameVersionReload);
        estimate.show(route, roadLegs, !saving);
        if (!rowsEntered) {
            rowsEntered = true;
            TravelUi.enterStagger(rows);
        }
    }

    private static String legKey(ItineraryRoute.Stop from, ItineraryRoute.Stop to) {
        // Endpoints, not just ids (#568): a same-id stop at moved
        // coordinates is a different leg and must not inherit the
        // old leg's querying mark or duration.
        return from.id + "@" + from.latitude + "," + from.longitude
            + "->" + to.id + "@" + to.latitude + "," + to.longitude;
    }

    private String legDuration(Map<String, RouteEstimate.Result> legs, String key) {
        RouteEstimate.Result result = legs.get(key);
        if (result != null) return RouteEstimate.duration(result);
        return queryingLegs.contains(key) ? RouteEstimate.duration(null) : "—";
    }

    private void renderProgress(ItineraryVisitProgress progress, boolean dirty) {
        progressStatus.setVisibility(android.view.View.VISIBLE);
        nextStop.setVisibility(!dirty && progress != null && progress.next != null
            ? android.view.View.VISIBLE : android.view.View.GONE);
        nextStop.setEnabled(!saving);
        String text;
        if (comparingDraft())
            text = "未保存的站序：" + ItineraryRoute.parse(pendingDraft).title();
        else if (dirty) text = "保存站点改动后可继续记录到访。";
        else if (progress == null) text = "暂时无法读取到访进度，请从历史行程重新打开。";
        else {
            String count = "到访进度 " + progress.visited + "/" + entry.route.stops().size();
            text = count + (progress.next == null
                ? " · 全部到访" : " · 下一站：" + progress.next.name);
        }
        // The failure notice rides every render until the user
        // retries or another visit settles (#802); road results
        // update durations without wiping it.
        if (visitFailureNotice != null) text = visitFailureNotice + " " + text;
        progressStatus.setText(text);
    }

    private void markVisit(ItineraryRoute.Stop stop, boolean mark) {
        if (saving || dirty() || visited == null) return;
        // A new attempt supersedes the old failure notice (#802).
        visitFailureNotice = null;
        // Record the write before dispatching it: if the page is
        // recreated before the result returns, saved state carries
        // it to the restored page, which replays it (#367).
        pendingVisit = new ItineraryVisitProgress.PendingVisit(
            stop.id, mark, entry.routeJson);
        applyVisit(pendingVisit);
    }

    /**
     * The restored page read progress that may predate a visit write
     * accepted before recreation (#367). Replay that write -- the
     * store operation is idempotent and VISIT_IO keeps it ordered
     * behind the original -- unless the read already reflects it.
     * Only the write's final result refreshes progress; a failure
     * keeps the restored (original) progress.
     */
    private void replayPendingVisit() {
        if (pendingVisit == null || entry == null) return;
        if (pendingVisit.reflectedIn(visited)) {
            pendingVisit = null;
            return;
        }
        applyVisit(pendingVisit);
    }

    private void applyVisit(ItineraryVisitProgress.PendingVisit pending) {
        saving = true;
        render();
        VISIT_IO.execute(() -> {
            ItineraryDayStore.State snapshot = null;
            boolean committed = false;
            boolean failed = false;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                committed = store.setVisited(id, pending.expectedRoute,
                    pending.stopId, pending.mark) != null;
                // A day edit changes the next stop without changing route_json.
                // Never combine the returned marks with the old order (#834).
                if (committed) snapshot = ItineraryDayStore.loadSnapshot(store, id);
            } catch (RuntimeException ignored) { failed = !committed; }
            ItineraryDayStore.State result = snapshot;
            boolean saved = committed;
            boolean storageFailed = failed;
            runOnUiThread(() -> {
                if (!active() || pendingVisit != pending) return;
                saving = false;
                pendingVisit = null;
                if (!pending.expectedRoute.equals(entry.routeJson)) {
                    // Recreation already loaded a newer version. Leave it intact.
                    render();
                    return;
                }
                var outcome = pending.outcome(saved, storageFailed,
                    result == null ? null : result.entry.routeJson);
                if (outcome == ItineraryVisitProgress.PendingVisit.Outcome.READY) {
                    // Same route_json: retain the displayed route object.
                    // A new identity would reset the user's camera (#425).
                    visited = result.visited;
                    scheduleUnknown = false;
                    readOnly = result.stored != null;
                    scheduleDays = readOnly ? result.days : null;
                    scheduleOrder = readOnly ? result.days.orderedStops(route) : null;
                } else if (!storageFailed) {
                    // No verified order: don't offer a stale visit, edit or next stop.
                    // Only a route conflict also invalidates per-stop directions.
                    routeReplaced = outcome != ItineraryVisitProgress.PendingVisit.Outcome.UNREADABLE;
                    visited = null;
                    scheduleOrder = null;
                    scheduleDays = null;
                    readOnly = scheduleUnknown = true;
                }
                // Only the retryable failure is retained as state
                // (#802); the other outcomes already render through
                // progress being unknown/replaced. A settled visit
                // clears any earlier failure.
                visitFailureNotice = outcome
                        == ItineraryVisitProgress.PendingVisit.Outcome.FAILED
                    ? outcome.notice : null;
                render();
                if (outcome.notice != null && visitFailureNotice == null)
                    progressStatus.setText(outcome.notice);
            });
        });
    }

    private void chooseDirections(ItineraryRoute.Stop stop) {
        if (routeReplaced) return;
        // Opening directions supersedes a replacement pick still
        // reading saved places (or already open), like a route
        // change does (#360): otherwise the late picker stacks
        // over this chooser and must be closed before the
        // directions mode can be picked (#700).
        replacementRequest++;
        if (replacementPicker != null) replacementPicker.dismiss();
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

    private boolean comparingDraft() {
        return readOnly && !scheduleUnknown && pendingDraft != null;
    }

    private boolean dirty() {
        if (comparingDraft()) return true;
        String before = originalDraft != null ? originalDraft.toJson() : entry == null ? null : entry.routeJson;
        return route != null && before != null && !before.equals(route.toJson());
    }

    private void change(ItineraryRoute next) {
        if (saving || readOnly) return;
        // A route change supersedes any pending/open replacement
        // picker: cancel it outright instead of leaving a dialog
        // whose taps no longer apply (#360).
        replacementRequest++;
        if (replacementPicker != null) replacementPicker.dismiss();
        route = next;
        render();
    }

    private void pickReplacement(int index) {
        if (saving || readOnly || route == null) return;
        ItineraryRoute before = route;
        int request = ++replacementRequest;
        if (replacementPicker != null) replacementPicker.dismiss();
        io.execute(() -> {
            List<SavedPlaceLinks.Replacement> choices = new ArrayList<>();
            boolean failed = false;
            try {
                for (SavedPlaceLinks.Replacement candidate : SavedPlaceLinks.forReplacement(this)) {
                    boolean present = false;
                    for (ItineraryRoute.Stop stop : before.stops()) {
                        if (stop.id.equals(candidate.stop.id)) { present = true; break; }
                    }
                    if (!present) choices.add(candidate);
                }
            } catch (Exception ignored) { failed = true; }
            boolean readFailed = failed;
            runOnUiThread(() -> {
                if (!active() || saving || route != before
                        || request != replacementRequest) return;
                if (choices.isEmpty()) {
                    status.setText(readFailed ? "暂时无法读取本机收藏。" : "先收藏一个不在此行程中的真实地图地点。");
                    return;
                }
                // Same-name收藏 must be tellable apart (#229): labels
                // add address/coordinates; submission keeps the
                // original stop id and coordinates.
                List<ReplacementLabels.Candidate> labelled = new ArrayList<>();
                for (SavedPlaceLinks.Replacement choice : choices) {
                    labelled.add(new ReplacementLabels.Candidate(choice.stop.name,
                            choice.address, choice.stop.longitude, choice.stop.latitude));
                }
                String[] names = ReplacementLabels.of(labelled).toArray(new String[0]);
                AlertDialog dialog = new AlertDialog.Builder(this).setTitle("从本机收藏替换")
                    .setItems(names, (ignored, picked) -> {
                        if (!saving && route == before
                                && request == replacementRequest)
                            change(before.replace(index, choices.get(picked).stop));
                    }).setNegativeButton("取消", null).create();
                replacementPicker = dialog;
                dialog.setOnDismissListener(d -> {
                    if (replacementPicker == dialog) replacementPicker = null;
                });
                dialog.show();
            });
        });
    }

    private void save() {
        if (saving || readOnly || !dirty()) return;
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
            boolean frozenNow = false;
            boolean conflictNow = false;
            DeviceItineraryStore.Entry updated = null;
            Set<String> persisted = null;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                // A day layout may have been saved after this page loaded;
                // re-check so that case reads as read-only, not a retryable error.
                frozenNow = ItineraryDayStore.hasSchedule(store, id);
                // Rotation during a queued save can leave this page with a
                // stale baseline after the original write landed (#254):
                // if the store already holds exactly the proposed route,
                // that save succeeded -- do not CAS it again and report
                // the zero-row update as a failure.
                DeviceItineraryStore.Entry current = null;
                boolean readCurrent = false;
                if (!frozenNow) {
                    try {
                        current = store.get(id);
                        readCurrent = current != null;
                    } catch (RuntimeException ignored) { /* Fall back to the CAS below. */ }
                }
                var decision = frozenNow || readCurrent
                    ? HistoryRouteSave.decide(frozenNow, current == null ? null : current.routeJson,
                        expected, proposed.toJson())
                    : HistoryRouteSave.Decision.WRITE;
                if (decision == HistoryRouteSave.Decision.CONFLICT) {
                    // Stored route is neither the baseline nor the
                    // proposal (#444): retrying with the stale baseline
                    // can never write, so report a conflict, not a
                    // retryable failure. The edit stays on this page.
                    conflictNow = true;
                } else if (decision == HistoryRouteSave.Decision.ALREADY_SAVED) {
                    committed = true;
                    updated = current.route == null ? null : current;
                } else if (decision == HistoryRouteSave.Decision.WRITE) {
                    try {
                        committed = store.updateRoute(id, expected, proposed);
                    } catch (RuntimeException refused) {
                        // The layout trigger can win after the first check (#821).
                    }
                    if (!committed) frozenNow = ItineraryDayStore.hasSchedule(store, id);
                    if (!committed && !frozenNow) {
                        // The write may have landed between the read and
                        // the CAS (the pre-rotation save); re-check once.
                        try {
                            DeviceItineraryStore.Entry landed = store.get(id);
                            var landedDecision = landed == null ? null
                                : HistoryRouteSave.decide(false,
                                    landed.routeJson, expected, proposed.toJson());
                            if (landedDecision
                                    == HistoryRouteSave.Decision.ALREADY_SAVED) {
                                committed = true;
                                updated = landed.route == null ? null : landed;
                            } else if (landedDecision
                                    == HistoryRouteSave.Decision.CONFLICT) {
                                // Another edit landed between the read
                                // and the CAS (#444): same conflict.
                                conflictNow = true;
                            }
                        } catch (RuntimeException ignored) { /* Report the failure below. */ }
                    }
                }
                if (committed) {
                    // The route is already saved; a failed read-back must not be
                    // reported as a failed save, or a retry would CAS against the
                    // stale routeJson and could never succeed. Fall back to the
                    // proposed route locally and leave visited null (the existing
                    // "暂时无法读取到访进度" degradation) instead.
                    if (updated == null) {
                        try {
                            updated = store.get(id);
                            if (updated != null && updated.route == null) updated = null;
                        } catch (RuntimeException ignored) { updated = null; }
                    }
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
            boolean frozen = frozenNow;
            boolean conflict = conflictNow;
            runOnUiThread(() -> {
                if (!active()) return;
                saving = false;
                if (frozen) {
                    // Keep the unsaved edit out of the map. Re-read the
                    // actual saved order through the same path as rotation.
                    pendingOriginal = expected;
                    pendingDraft = proposed.toJson();
                    readOnly = true;
                    route = entry.route;
                    render();
                    load(null);
                } else if (saved) {
                    entry = result != null ? result : before.withSavedRoute(proposed);
                    route = entry.route;
                    visited = progress;
                    render();
                    status.setText("已保存。原始安排时间不会随手动编辑更新。");
                } else {
                    render();
                    status.setText(HistoryRouteSave.failureMessage(conflict));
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
        if (!HistoryRouteLoad.confirmDiscard(dirty(), pendingOriginal, pendingDraft)) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this).setTitle("离开并放弃未保存的修改？")
            .setNegativeButton(readOnly ? "留在本页" : "继续编辑", null)
            .setPositiveButton("放弃修改", (d, w) -> finish()).show();
    }

    @Override protected void onResume() {
        super.onResume();
        if (map != null) map.resume();
        // Returning to a page holding an unjudged draft (#614):
        // re-read once so a recovered schedule state restores it
        // (or a real conflict is finally stated) instead of the
        // edit waiting for another rotation.
        if (entry != null && scheduleUnknown && pendingDraft != null
                && !saving)
            load(null);
        // onStop invalidated provider durations; repaint legs so they show "—" again.
        // Draft routes repaint too (#706), not only history trips.
        if (route != null) render();
    }
    @Override protected void onPause() { if (map != null) map.pause(); super.onPause(); }
    @Override protected void onStop() {
        if (estimate != null) estimate.invalidate();
        super.onStop();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean(SHEET_COLLAPSED, sheetCollapsed);
        if (pendingVisit != null) {
            state.putString(VISIT_STOP, pendingVisit.stopId);
            state.putBoolean(VISIT_MARK, pendingVisit.mark);
            state.putString(VISIT_ROUTE, pendingVisit.expectedRoute);
        }
        if (map != null) map.saveMap(state);
        if (dirty() && !comparingDraft()) {
            if (entry != null) state.putString(ORIGINAL, entry.routeJson);
            state.putString(DRAFT, route.toJson());
        } else if (pendingDraft != null) {
            // Recreation again before the record read landed (#553),
            // or during a schedule re-read (#614) or read-only
            // comparison (#821): carry the original pair through
            // untouched so the next page can still judge it.
            if (pendingOriginal != null) state.putString(ORIGINAL, pendingOriginal);
            state.putString(DRAFT, pendingDraft);
        }
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        if (replacementPicker != null) replacementPicker.dismiss();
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
        button.setTextSize(14);
        TravelUi.soften(this, button, 0x8cd9ecec, TravelUi.BLUE, 16);
        button.setOnClickListener(listener);
        return button;
    }
}
