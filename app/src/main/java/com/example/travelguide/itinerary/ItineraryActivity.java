package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.widget.Toast;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.places.AmapGate;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.BuildConfig;
import com.example.travelguide.R;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

public final class ItineraryActivity extends Activity {
    private static final String PLACES = "itinerary_places";
    private static final String IDS = "itinerary_ids";
    private static final String SELECTED_ROUTE = "itinerary_selected_route";
    private static final String PLANNED_ROUTE = "itinerary_planned_route";
    private static final String PLAN = "displayed_plan";
    private static final String REVISION = "draft_revision";
    private static final String MAP_OWNER = "map_preview_owner";
    // The draft the travel map is showing, handed back by its
    // 「回对话修改行程」 entry (#849) so a chat recreated after the
    // original was exited adopts that draft instead of opening blank.
    public static final String MAP_DRAFT_ROUTE = "map_draft_route";
    public static final String MAP_DRAFT_REVISION = "map_draft_revision";
    private static final int EDIT_DRAFT = 36;
    private static final String DEMO = "is_demo_plan";
    private static final String ERROR = "request_error";
    private static final String REQUEST = "requested_preferences";
    private static final String SAMPLE_PLACES = "sample_places";
    private static final String SAVED = "saved_fingerprint";
    private static final String PENDING_SAVE = "pending_save_fingerprint";
    private static final String SAVE_OPERATION = "save_operation_id";
    private static final String DRAFT = "draft_preferences";
    // Whether DRAFT holds the system-generated retry copy of the last
    // request (saved against process death, #237) rather than text
    // the user actually typed, which may coincidentally be identical
    // to the last request (#466).
    private static final String DRAFT_RETRY_COPY = "draft_is_retry_copy";
    // The recognised deliberate-stop / cancelled-waiting failures
    // (#853): one spelling shared by planFailure and the hint check,
    // so a stopped plan never gains a retry nudge by drift.
    private static final String STOPPED_ERROR = "此行程已停止。";
    private static final String CANCELLED_ERROR = "已取消等待此行程。";
    private static final String PICK_COORDINATES = "先从出行页选择带坐标的地图地点";
    private static final String PICK_THREE_PLACES = "先在出行页选择 3 个地点";
    private static final int INK = TravelUi.INK;
    private static final int MUTED = TravelUi.SECONDARY;
    private static final int ACCENT = TravelUi.BLUE;
    private static final int WHITE = TravelUi.WHITE;

    private final ExecutorService historyIo = Executors.newSingleThreadExecutor();
    private final ExecutorService planIo = Executors.newSingleThreadExecutor();
    private ArrayList<PlanRow> rows;
    private ArrayList<String> originalIds;
    private boolean loading;
    private String error;
    private final String endpoint = BuildConfig.OVSA_ITINERARY_URL.trim();
    private final String draftEndpoint = BuildConfig.OVSA_PLAN_TRIP_URL.trim();
    private final String mapDraftEndpoint = BuildConfig.OVSA_MAP_DRAFT_URL.trim();
    private volatile long requestGeneration;
    private String draftRevision;
    // A local display ticket, never a server receipt or a save identifier.
    private String mapOwner;
    private AsyncMapDraft asyncDraft;
    private AsyncPlanTrip asyncPlan;
    private Future<?> receiptCheck;
    private AsyncMapDraft.Progress receiptProgress;
    private boolean screenResumed;
    private final Runnable roadRefresh = this::refreshRoadRows;
    private long sequence;
    private java.util.concurrent.Future<?> planJob;
    private TextView progressLabel;
    private String taskStage;
    // This page's stage observer on asyncPlan (#835), unregistered
    // on destroy only if a recreated page has not replaced it.
    private java.util.function.Consumer<String> stageObserver;
    private LinearLayout replies;
    private ScrollView conversation;
    private EditText composer;
    private Button send;
    private List<String> places;
    // Bubble entrance bookkeeping: render() rebuilds every view, so only a
    // genuinely new request / plan state may pop in, not every re-render.
    private String animatedRequest;
    private String animatedPlan;
    private boolean heroEntered;
    private String lastRequest;
    private ItineraryRoute selectedRoute, plannedRoute;
    private DraftEditorRoads draftEditorRoads;
    private String savedFingerprint;
    // Fingerprint of an accepted save whose completion has not been observed by
    // this instance; survives recreation so the new instance can reconcile.
    private String pendingSaveFingerprint;
    // Rotation must wait for the accepted write, not race it with an
    // early database read (#824). Only the ID/fingerprint go in the Bundle.
    private record SaveWrite(String operationId, String fingerprint,
            CompletableFuture<DeviceItineraryStore.SaveResult> result) {}
    private SaveWrite saving;
    private boolean reconcilingSave;
    // Identity of this plan's save: minted per independent plan, restored
    // across recreation so a retry dedupes against itself only (#115).
    private String saveOperationId;

    /**
     * Fewest stops the configured planner entry accepts (#728/#771):
     * one on the new plan-trip entry, three on every legacy entry.
     * Map entries that supplement their own points from the saved
     * places use this same minimum to decide whether a failed
     * supplement read may block planning, instead of assuming three.
     */
    public static int plannerMinStops() {
        return PlannerEntry.decide(BuildConfig.OVSA_PLAN_TRIP_URL,
            BuildConfig.OVSA_MAP_DRAFT_URL,
            BuildConfig.OVSA_ASYNC_MAP_DRAFT).minStops();
    }

    /**
     * @param pickerSelection host-owned unsubmitted selection (place IDs),
     *        kept in the host's saved state so rotation does not lose the
     *        places already checked (#241). The dialog updates it on every
     *        toggle and clears it on cancel/submit; it never starts a plan
     *        by itself. May be null for a throwaway selection.
     */
    public static void chooseFrom(Activity from, List<String> names, List<String> ids,
            List<String> addresses, List<ItineraryRoute.Stop> coordinateCandidates,
            ArrayList<String> pickerSelection) {
        // Only places with a usable coordinate stop may be picked: a
        // coordinate-less result stays in the ordinary list but is not
        // offered here, instead of filling a slot and failing at submit
        // (#129). ordered() also drops IDs whose candidates disagree.
        // Addresses filter in step with names/IDs so same-name labels
        // (#128) stay aligned with the rows that survive.
        // One pass over the candidates (#563): ordered() per stop
        // rebuilt the whole index each time on the UI thread.
        java.util.Set<String> plannableIds =
            ItineraryRoute.plannableIds(coordinateCandidates);
        var plannable = PlannablePlaces.filter(names, ids, addresses, plannableIds);
        // Deduped by original ID: the same place listed twice must not be
        // pickable twice, while same-name branches each keep a row (#87).
        // Every candidate is offered and the dialog list scrolls to reach
        // them all; only the number chosen is capped, at 3 (#127). Rows
        // render labels (name + address on a name collision, #128); picked
        // values below stay the real names/IDs.
        var offered = PlaceSelection.options(plannable.names(), plannable.ids(),
            plannable.addresses());
        ArrayList<String> options = offered.names();
        ArrayList<String> labels = offered.labels();
        ArrayList<String> originals = offered.ids() != null ? offered.ids()
            : new ArrayList<>(java.util.Collections.nCopies(options.size(), null));
        // The new plan-trip entry plans 1-3 stops (#728); legacy
        // entries keep requiring three. Zero chosen never submits.
        int minStops = plannerMinStops();
        if (options.size() < minStops) {
            String reason = plannable.excludedNoCoordinate() > 0
                ? "当前列表只有 " + options.size() + " 个带坐标、可规划的地点，另有 "
                    + plannable.excludedNoCoordinate()
                    + " 个地点没有可用坐标，不能排进行程。先搜索或收藏满 "
                    + minStops + " 个带坐标的真实地点。"
                : "先搜索或收藏 " + minStops + " 个带坐标的真实地点。";
            new AlertDialog.Builder(from).setTitle("还没有可选地点")
                .setMessage(reason)
                .setPositiveButton("返回", null)
                .show();
            return;
        }
        // Restore the unsubmitted checks by place ID (#241) and prune the
        // host's list to what is actually offered now, so a stale ID from
        // an earlier list cannot ride along into a later picker.
        LinkedHashSet<Integer> chosen = new LinkedHashSet<>(
            PlaceSelection.restoredChosen(originals, pickerSelection));
        if (pickerSelection != null) {
            pickerSelection.clear();
            for (int index : chosen) pickerSelection.add(originals.get(index));
        }
        boolean[] checkedRows = new boolean[labels.size()];
        for (int index : chosen) checkedRows[index] = true;
        AlertDialog dialog = new AlertDialog.Builder(from)
            .setTitle((minStops < 3 ? "选择 1–3 个地点" : "选择 3 个地点")
                + (plannable.excludedNoCoordinate() > 0
                    ? "（已隐藏 " + plannable.excludedNoCoordinate() + " 个无坐标地点）"
                    : ""))
            .setMultiChoiceItems(labels.toArray(new String[0]), checkedRows,
                    (d, index, checked) -> {
                AlertDialog shown = (AlertDialog) d;
                if (!checked) chosen.remove(index);
                else if (chosen.size() < 3) chosen.add(index);
                else shown.getListView().setItemChecked(index, false);
                if (pickerSelection != null) {
                    pickerSelection.clear();
                    for (int kept : chosen) pickerSelection.add(originals.get(kept));
                }
                shown.getButton(AlertDialog.BUTTON_POSITIVE)
                    .setEnabled(chosen.size() >= minStops);
            })
            .setNegativeButton("取消", (d, w) -> {
                if (pickerSelection != null) pickerSelection.clear();
            })
            .setPositiveButton("去排行程", (d, w) -> {
                ArrayList<String> picked = new ArrayList<>(), pickedIds = new ArrayList<>();
                for (int index : chosen) {
                    picked.add(options.get(index));
                    pickedIds.add(originals.get(index));
                }
                if (pickerSelection != null) pickerSelection.clear();
                from.startActivity(chatIntent(from, picked, pickedIds, coordinateCandidates));
            }).create();
        // System back / outside touch cancels the dialog without the
        // negative button: abandon the unsubmitted checks exactly like
        // tapping 取消, so reopening starts empty (#401). Recreation
        // dismisses the dialog without cancelling it, so the #241
        // rotation restore of pickerSelection is untouched -- an
        // OnDismissListener here would break that.
        dialog.setOnCancelListener(d -> {
            if (pickerSelection != null) pickerSelection.clear();
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            .setEnabled(chosen.size() >= minStops);
    }

    // Reuse the existing chat page when there is one; the explicit PLACES
    // extra marks a deliberate new selection,
    // unlike a tab switch, which carries no extra and must keep the state.
    static Intent chatIntent(android.content.Context from, ArrayList<String> picked, ArrayList<String> pickedIds,
            List<ItineraryRoute.Stop> candidates) {
        Intent intent = new Intent(from, ItineraryActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putStringArrayListExtra(PLACES, picked);
        if (pickedIds != null) {
            intent.putStringArrayListExtra(IDS, pickedIds);
            ItineraryRoute route = ItineraryRoute.ordered(candidates, pickedIds);
            if (route != null) intent.putExtra(SELECTED_ROUTE, route.toJson());
        }
        return intent;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ArrayList<String> intentIds = getIntent().getStringArrayListExtra(IDS);
        ArrayList<String> restored = state == null || state.getBoolean(SAMPLE_PLACES) ? null
            : state.getStringArrayList(PLACES);
        // Names, original IDs and route coordinates are one selection
        // (#610): after reuse for a new selection and process death,
        // Android hands back the original launch Intent plus the
        // latest saved state, so taking names from state but IDs and
        // route from the Intent displayed the new places while the
        // planner submitted the old ones. Restore the whole trio
        // from state when a selection was saved -- a state saved by
        // an older build without IDs/route must not be spliced with
        // the Intent's stale pair either -- and use the Intent trio
        // only when nothing was saved.
        boolean restoredSelection = restored != null && !restored.isEmpty();
        // Names and IDs normalize together (dedupe by ID, not name) so a
        // same-name selection stays at 3 and aligned across recreation.
        var selection = PlaceSelection.normalize(
            restoredSelection ? restored
                : getIntent().getStringArrayListExtra(PLACES),
            restoredSelection ? state.getStringArrayList(IDS) : intentIds, 3);
        places = selection.names();
        originalIds = selection.ids();
        selectedRoute = ItineraryRoute.parse(restoredSelection
            ? state.getString(SELECTED_ROUTE)
            : getIntent().getStringExtra(SELECTED_ROUTE));
        if (state == null && getIntent().hasExtra(PLACES) && !places.isEmpty())
            mapOwner = TripMapPreview.claim(null);
        LinearLayout page = column();
        // Lightweight glass bar floating over the page gradient.
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(10), dp(18), dp(10));
        LinearLayout barText = column();
        barText.addView(TravelUi.heading(this, "AI 行程", 28));
        barText.addView(label(!hasPlannerEndpoint() ? "未连接行程服务" : "使用行程服务", 13, MUTED, false));
        bar.addView(barText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView statusDot = label("●", 12, ACCENT, true);
        statusDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.addView(statusDot);
        LinearLayout.LayoutParams barSpace = new LinearLayout.LayoutParams(-1, -2);
        barSpace.setMargins(dp(16), dp(10), dp(16), dp(4));
        View barWrap = TravelUi.glassWrap(this, null, bar, 26);
        page.addView(barWrap, barSpace);

        conversation = new ScrollView(this);
        conversation.setFillViewport(true);
        conversation.setClipToPadding(false);
        replies = TravelUi.column(this);
        replies.setPadding(TravelUi.dp(this, 16), TravelUi.dp(this, 10), TravelUi.dp(this, 16), TravelUi.dp(this, 16));
        conversation.addView(replies);
        page.addView(conversation, new LinearLayout.LayoutParams(-1, 0, 1));

        // Glass composer floating over the gradient; circular send key.
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(8), dp(8), dp(8), dp(8));
        composer = new EditText(this);
        composer.setHint("说说你的偏好");
        composer.setTextSize(15);
        composer.setTextColor(INK);
        composer.setHintTextColor(MUTED);
        composer.setSingleLine(true);
        composer.setImeOptions(EditorInfo.IME_ACTION_SEND);
        // No LengthFilter: it would silently cut a pasted preference at
        // 120 characters even though the draft entries accept 240 (#213).
        // submit() checks the receiving entry's limit and asks the user
        // to trim instead of dropping the tail without a word.
        composer.setPadding(dp(16), dp(10), dp(16), dp(10));
        composer.setBackground(TravelUi.outline(this, 0x99ffffff, 16));
        composer.setMinimumHeight(dp(52));
        controls.addView(composer, new LinearLayout.LayoutParams(0, -2, 1));
        // Icon-only send key (#62); the meaning stays as the accessible
        // name and the long-press tooltip.
        send = button("", true);
        send.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ico_send, 0, 0, 0);
        send.setContentDescription("发送");
        send.setTooltipText("发送");
        LinearLayout.LayoutParams sendSpace = new LinearLayout.LayoutParams(dp(56), dp(56));
        sendSpace.leftMargin = dp(8);
        TravelUi.soften(this, send, ACCENT, WHITE, 28);
        send.setPadding(0, 0, 0, 0);
        controls.addView(send, sendSpace);
        LinearLayout.LayoutParams composerSpace = new LinearLayout.LayoutParams(-1, -2);
        composerSpace.setMargins(dp(16), dp(4), dp(16), dp(6));
        View composerWrap = TravelUi.glassWrap(this, null, controls, 26);
        page.addView(composerWrap, composerSpace);
        View tabs = TravelUi.tabs(this, TravelUi.Tab.CHAT);
        TravelUi.dock(this, page, tabs);
        TravelUi.inset(this, page);
        send.setOnClickListener(v -> submit());
        composer.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            submit();
            return true;
        });
        page.setFocusableInTouchMode(true);
        setContentView(page);
        TravelUi.reveal(barWrap);
        TravelUi.reveal(composerWrap, TravelUi.STAGGER_STEP_MS);
        TravelUi.reveal(tabs, 2 * TravelUi.STAGGER_STEP_MS);
        page.requestFocus();
        if (state != null) {
            if (!state.getBoolean(DEMO) && !state.getBoolean(SAMPLE_PLACES)) {
                lastRequest = state.getString(REQUEST);
                rows = decodeRows(state.getStringArrayList(PLAN));
                plannedRoute = ItineraryRoute.parse(state.getString(PLANNED_ROUTE));
                if (plannedRoute != null) draftRevision = state.getString(REVISION);
                error = state.getString(ERROR);
                savedFingerprint = state.getString(SAVED);
                pendingSaveFingerprint = state.getString(PENDING_SAVE);
                saveOperationId = state.getString(SAVE_OPERATION);
                mapOwner = state.getString(MAP_OWNER);
            }
            composer.setText(state.getString(DRAFT, ""));
            // Process death dropped the in-process map preview
            // while this session's confirmed draft survived in
            // saved state (#726): republish its stops so the
            // travel map shows the same draft, stops-only with
            // the roads honestly marked unrestored. Rotation in
            // the same process keeps the drawn roads instead
            // (restoreConfirmed no-ops then). No new draft
            // request is sent either way.
            if (plannedRoute != null && draftRevision != null)
                TripMapPreview.restoreConfirmed(plannedRoute, draftRevision);
        }
        // Fresh chat opened from the map's edit entry after the
        // original conversation was exited (#849): adopt the draft
        // the map still shows. Saved state (rotation/process death)
        // already restored its own draft above and wins.
        if (state == null) adoptMapDraft(getIntent());
        if (getLastNonConfigurationInstance() instanceof DraftEditorRoads roads
                && roads.owns(plannedRoute, draftRevision)) draftEditorRoads = roads;
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof SaveWrite write && rows != null
                && write.operationId().equals(saveOperationId)
                && write.fingerprint().equals(pendingSaveFingerprint)
                && write.fingerprint().equals(currentFingerprint())) {
            observeSave(write, requestGeneration);
            return;
        }
        boolean resumingReceipt = retained instanceof AsyncMapDraft && lastRequest != null
                && lastRequest.equals(((AsyncMapDraft) retained).goal)
            || retained instanceof AsyncPlanTrip && lastRequest != null
                && lastRequest.equals(((AsyncPlanTrip) retained).goal);
        if (resumingReceipt && state != null && state.getBoolean(DRAFT_RETRY_COPY)) {
            // Rotation in the same process: the original receipt resumes,
            // so the retry copy saved against process death (#237) must
            // not sit in the composer ready to resend. Text the user
            // actually typed meanwhile is kept even when it happens to
            // equal the last request (#466): only the recorded
            // system-generated copy is cleared, never by string equality.
            composer.setText("");
        }
        if (retained instanceof AsyncMapDraft && lastRequest != null
                && lastRequest.equals(((AsyncMapDraft) retained).goal)) {
            resumeDraftReceipt((AsyncMapDraft) retained);
        } else if (retained instanceof AsyncPlanTrip && lastRequest != null
                && lastRequest.equals(((AsyncPlanTrip) retained).goal)) {
            // Rotation while the plan-trip ticket was still awaiting its
            // reply: keep polling the original receipt, never resubmit (#125).
            resumePlanReceipt((AsyncPlanTrip) retained);
        } else render();
        reconcilePendingSave();
    }

    @Override public Object onRetainNonConfigurationInstance() {
        // Preserve trusted evidence only when it does not displace an
        // in-flight request or a save's own rotation handoff.
        if (draftEditorRoads != null && pendingSaveFingerprint == null
                && asyncPlan == null && asyncDraft == null) return draftEditorRoads;
        // Receipts live in this process only; do not put them into the saved Bundle.
        // At most one receipt flow is active at a time (PlannerEntry decides).
        if (saving != null) return saving;
        return asyncPlan != null ? asyncPlan : asyncDraft;
    }

    /**
     * Adopts the draft the travel map handed back (#849): the route
     * and revision exactly as drawn, stop rows only -- no request,
     * times, modes or tips are invented for a conversation this
     * instance never had. The map owner ticket transfers with the
     * matching revision so editing keeps the retained roads.
     */
    private boolean adoptMapDraft(Intent intent) {
        if (intent == null || plannedRoute != null) return false;
        ItineraryRoute route = ItineraryRoute.parse(
            intent.getStringExtra(MAP_DRAFT_ROUTE));
        if (route == null) return false;
        String revision = intent.getStringExtra(MAP_DRAFT_REVISION);
        places = new ArrayList<>();
        originalIds = new ArrayList<>();
        for (ItineraryRoute.Stop stop : route.stops()) {
            places.add(stop.name);
            originalIds.add(stop.id);
        }
        selectedRoute = route;
        plannedRoute = route;
        draftRevision = revision;
        rows = new ArrayList<>();
        for (ItineraryRoute.Stop stop : route.stops())
            rows.add(PlanRow.stop(stop.name));
        rows.add(PlanRow.tip("提示：已从地图带回这份草案，可继续编辑或保存。"));
        error = null;
        savedFingerprint = null;
        pendingSaveFingerprint = null;
        saveOperationId = java.util.UUID.randomUUID().toString();
        mapOwner = TripMapPreview.ownerTicketFor(revision);
        return true;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // The map's edit entry carries the shown draft (#849). A
        // live chat already holding that draft keeps its whole
        // conversation; a live chat with no draft (or a different
        // one still loading) is not clobbered either -- only an
        // idle chat without a draft adopts, so the entry never
        // lands on a blank page while the map shows a trip.
        if (intent.hasExtra(MAP_DRAFT_ROUTE)) {
            if (plannedRoute == null && !loading && adoptMapDraft(intent)) {
                setIntent(intent);
                render();
            }
            return;
        }
        // A tab switch reuses this page with no PLACES extra: keep the
        // conversation exactly as it was. Only an explicit new selection
        // from the map/list replaces the places.
        if (!intent.hasExtra(PLACES)) return;
        var selection = PlaceSelection.normalize(intent.getStringArrayListExtra(PLACES),
            intent.getStringArrayListExtra(IDS), 3);
        // Re-picking exactly the same places (IDs, coordinates, order)
        // re-enters this conversation; it must not discard the draft,
        // messages or unsent input (#250). Only a real change below
        // starts a new draft.
        String routeJson = intent.getStringExtra(SELECTED_ROUTE);
        if (PlaceSelection.sameSelection(places, originalIds,
                selectedRoute == null ? null : selectedRoute.toJson(),
                selection, routeJson)) {
            setIntent(intent);
            return;
        }
        ItineraryRoute incomingRoute = ItineraryRoute.parse(routeJson);
        // The first picker result completes an unsent plan, rather than
        // switching away from an older one. Keep the EditText itself intact.
        boolean keepUnsent = composer.length() > 0 && places.isEmpty() && selectedRoute == null
            && lastRequest == null && rows == null && plannedRoute == null && !loading
            && asyncDraft == null && asyncPlan == null;
        if (keepUnsent && (incomingRoute == null
                || selection.names().size() < PlannerEntry.decide(
                    draftEndpoint, mapDraftEndpoint, BuildConfig.OVSA_ASYNC_MAP_DRAFT).minStops()
                || !incomingRoute.stops().stream().map(stop -> stop.id)
                    .collect(java.util.stream.Collectors.toList()).equals(selection.ids()))) {
            return;
        }
        cancelPlanWork();
        // The new selection supersedes any unconsumed preview from the old one.
        mapOwner = TripMapPreview.claim(null);
        setIntent(intent);
        places = selection.names();
        originalIds = selection.ids();
        selectedRoute = incomingRoute;
        plannedRoute = null;
        requestGeneration++;
        if (receiptCheck != null) receiptCheck.cancel(true);
        asyncDraft = null;
        asyncPlan = null;
        receiptCheck = null;
        receiptProgress = null;
        loading = false;
        lastRequest = null;
        draftRevision = null;
        clearDraftEditorRoads();
        plannedRoute = null;
        rows = null;
        error = null;
        savedFingerprint = null;
        pendingSaveFingerprint = null;
        saving = null;
        saveOperationId = null;
        if (!keepUnsent) composer.setText("");
        else {
            CharSequence validation = composer.getError();
            if (validation != null && (PICK_COORDINATES.contentEquals(validation)
                    || PICK_THREE_PLACES.contentEquals(validation))) composer.setError(null);
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(PLACES, new ArrayList<>(places));
        // The whole selection rides together (#610): names alone
        // would restore over the launch Intent's older IDs/route.
        if (originalIds != null)
            state.putStringArrayList(IDS, new ArrayList<>(originalIds));
        if (selectedRoute != null)
            state.putString(SELECTED_ROUTE, selectedRoute.toJson());
        state.putString(REQUEST, lastRequest);
        state.putString(REVISION, draftRevision);
        state.putString(SAVED, savedFingerprint);
        state.putString(PENDING_SAVE, pendingSaveFingerprint);
        state.putString(SAVE_OPERATION, saveOperationId);
        state.putString(MAP_OWNER, mapOwner);
        state.putStringArrayList(PLAN, encodeRows(rows));
        if (plannedRoute != null) state.putString(PLANNED_ROUTE, plannedRoute.toJson());
        state.putString(ERROR, asyncDraft != null || asyncPlan != null
            ? "此设备已无法继续查询上次回执，未重新发送。"
            : loading ? "请求已中断，请重试。" : error);
        String input = composer.getText().toString();
        // Any in-flight request (sync or async ticket) with nothing new
        // typed: the original preference is the manual-retry text if the
        // process dies and the receipt can no longer be checked (#237).
        // A newer draft the user typed meanwhile still wins, and the
        // receipt itself is never persisted or resent.
        state.putString(DRAFT, loading && input.isEmpty() ? lastRequest : input);
        // Record whether that draft is the system-generated retry copy
        // or the user's own typing, so a same-process resume clears
        // only the copy (#466).
        state.putBoolean(DRAFT_RETRY_COPY,
            loading && input.isEmpty() && lastRequest != null);
        super.onSaveInstanceState(state);
    }

    private boolean hasPlannerEndpoint() {
        return !endpoint.isEmpty() || !draftEndpoint.isEmpty() || !mapDraftEndpoint.isEmpty();
    }

    private void submit() {
        String text = PlannerInput.normalize(composer.getText().toString());
        if (text.isEmpty()) {
            composer.setError("先写一句偏好");
            return;
        }
        if (!hasPlannerEndpoint()) {
            composer.setError("未连接行程服务，暂时无法生成行程。");
            return;
        }
        PlannerEntry entry = PlannerEntry.decide(
            draftEndpoint, mapDraftEndpoint, BuildConfig.OVSA_ASYNC_MAP_DRAFT);
        // Legacy text entry only (#709): a pasted ordinary newline
        // survives the single-line display and would be rejected
        // locally after begin() cleared the previous plan, with no
        // request sent. Normalise it to a space here, in the
        // composer, before anything is cleared; the wire format,
        // the 120-char cap below and the newer entries are
        // unchanged. The composer keeps the original text if a
        // later check still stops the submit.
        if (entry == PlannerEntry.TEXT) text = PlannerInput.legacySingleLine(text);
        int limit = entry.preferenceLimit();
        if (text.length() > limit) {
            composer.setError("偏好最多 " + limit + " 字，请删减后再发送。");
            return;
        }
        // Check the raw map goal before begin() drops the draft (#789).
        // normalize() can trim unsupported controls at either edge.
        if (entry != PlannerEntry.TEXT && !OvsaClient.validCharacters(composer.getText(), true)) {
            composer.setError("偏好中有不支持的控制字符，请修改后再发送。");
            return;
        }
        requestPlan(text);
    }

    private void clearDraftEditorRoads() {
        if (draftEditorRoads != null) draftEditorRoads.revokeHandoffs();
        draftEditorRoads = null;
    }

    private void begin(String text) {
        lastRequest = text;
        draftRevision = null;
        clearDraftEditorRoads();
        // A new request supersedes any unconsumed preview from the previous draft.
        mapOwner = TripMapPreview.claim(null);
        taskStage = null;
        savedFingerprint = null;
        pendingSaveFingerprint = null;
        saving = null;
        saveOperationId = java.util.UUID.randomUUID().toString();
        rows = null;
        plannedRoute = null;
        error = null;
        composer.setText("");
        composer.clearFocus();
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(composer.getWindowToken(), 0);
    }

    private void showBottom() {
        render();
        conversation.post(() -> conversation.fullScroll(View.FOCUS_DOWN));
    }

    private boolean canSubmit() {
        return ItinerarySaveIdentity.canSubmit(loading, saving != null, reconcilingSave);
    }

    private void requestPlan(String text) {
        // Button and IME share this guard. Keep the editable input, the
        // current draft and its retry action until the write settles (#824).
        if (!canSubmit()) return;
        PlannerEntry entry = PlannerEntry.decide(
            draftEndpoint, mapDraftEndpoint, BuildConfig.OVSA_ASYNC_MAP_DRAFT);
        boolean async = entry == PlannerEntry.PLAN_TRIP;
        boolean nativeDraft = entry != PlannerEntry.TEXT;
        ItineraryRoute selected = selectedRoute;
        if (nativeDraft && selected == null) {
            composer.setError(PICK_COORDINATES);
            return;
        }
        if (entry == PlannerEntry.ASYNC_MAP_DRAFT) {
            begin(text);
            resumeDraftReceipt(new AsyncMapDraft(selected, text));
            return;
        }
        List<OvsaClient.Poi> pois = new ArrayList<>();
        if (!nativeDraft) {
            if (places.size() != 3 || originalIds == null || originalIds.size() != 3) {
                composer.setError(PICK_THREE_PLACES);
                return;
            }
            try {
                for (int i = 0; i < 3; i++) {
                    // Submit the normalized one-line name the picker
                    // already accepted (#612): a saved name spanning
                    // two lines lives on its route stop normalized
                    // (#219/#472) under the same original id, while
                    // the raw display name is rejected here and was
                    // misreported as a missing id. No matching stop
                    // (stale or absent route) falls back to the
                    // displayed name, still under the original id.
                    String name = places.get(i);
                    if (selected != null) for (ItineraryRoute.Stop stop : selected.stops())
                        if (stop.id.equals(originalIds.get(i))) name = stop.name;
                    pois.add(new OvsaClient.Poi(originalIds.get(i), name));
                }
            } catch (IllegalArgumentException error) {
                composer.setError("所选地点名称或原始标识不可用，请重新选择。");
                return;
            }
        }
        final var selection = selectedRoute;
        if (async && (selection == null || !selection.stops().stream().map(s -> s.id)
                .collect(java.util.stream.Collectors.toList()).equals(originalIds))) {
            composer.setError("请先在出行页选择 1–3 个可定位的真实地点。");
            return;
        }
        if (async) {
            begin(text);
            resumePlanReceipt(new AsyncPlanTrip(selection, text));
            return;
        }
        ++sequence;
        begin(text);
        long generation = ++requestGeneration;
        loading = true;
        showBottom();
        planJob = planIo.submit(() -> {
            if (generation != requestGeneration) return; // Do not send plans already replaced while queued.
            ArrayList<PlanRow> formatted = null;
            ItineraryRoute route = null;
            String revision = null, failure = null;
            try {
                if (nativeDraft) {
                    MapDraftWire.Reply reply = OvsaClient.forMapDraft(mapDraftEndpoint, BuildConfig.DEBUG)
                        .planMapDraft(selected, text);
                    route = reply.route;
                    revision = reply.revision;
                    formatted = draftRows(reply);
                    for (String note : reply.notes) formatted.add(PlanRow.tip("提示：" + note));
                } else {
                    OvsaClient client = OvsaClient.hasHttpScheme(endpoint)
                        ? OvsaClient.forDemo(endpoint, BuildConfig.DEBUG) : OvsaClient.forHttps(endpoint);
                    OvsaClient.Plan plan = client.plan(pois, text);
                    formatted = planRows(plan, pois);
                    if (selection != null) {
                        List<String> ordered = new ArrayList<>();
                        for (OvsaClient.Stop stop : plan.stops) ordered.add(stop.placeId);
                        route = ItineraryRoute.ordered(selection.stops(), ordered);
                    }
                }
            } catch (OvsaClient.Failure f) {
                failure = planFailure(f, false);
            } catch (IllegalArgumentException f) {
                failure = "行程服务地址不正确。";
            }
            finishPlan(generation, text, formatted, route, revision, failure);
        });
    }

    private void resumeDraftReceipt(AsyncMapDraft request) {
        asyncDraft = request;
        receiptProgress = null;
        long generation = ++requestGeneration;
        loading = true;
        error = null;
        showBottom();
        receiptCheck = planIo.submit(() -> {
            if (generation != requestGeneration) return;
            try {
                var client = OvsaClient.forMapDraft(mapDraftEndpoint, BuildConfig.DEBUG);
                var draft = request.await(client,
                    // isDestroyed stops this instance's polling after recreation or
                    // exit; the recreated instance resumes the same receipt, and
                    // startOnce serialization keeps the POST from being resent.
                    () -> generation == requestGeneration && !isDestroyed()
                        && !Thread.currentThread().isInterrupted(),
                    progress -> runOnUiThread(() -> {
                        if (!current(generation) || asyncDraft != request || receiptProgress == progress) return;
                        receiptProgress = progress;
                        showBottom();
                    }));
                if (draft == null) return;
                ArrayList<PlanRow> formatted = draftRows(draft);
                for (String note : draft.notes) formatted.add(PlanRow.tip("提示：" + note));
                finishPlan(generation, request.goal, formatted, draft.route, draft.revision, null);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (OvsaClient.Failure failure) {
                finishPlan(generation, request.goal, null, null, null, planFailure(failure, true));
            } catch (IllegalArgumentException invalid) {
                finishPlan(generation, request.goal, null, null, null, "行程服务地址不正确。");
            }
        });
    }

    private void resumePlanReceipt(AsyncPlanTrip request) {
        asyncPlan = request;
        final long requestId = ++sequence;
        long generation = ++requestGeneration;
        loading = true;
        error = null;
        // Observe before snapshotting (#835): an advance the old
        // page's in-flight GET brings back after this snapshot
        // still reaches this page, with no extra query.
        stageObserver = stage -> runOnUiThread(() -> showStage(requestId, stage));
        request.observeStage(stageObserver);
        taskStage = request.stage();
        showBottom();
        receiptCheck = planIo.submit(() -> {
            if (generation != requestGeneration) return;
            try {
                var client = new PlanTripClient(draftEndpoint, BuildConfig.DEBUG);
                // isDestroyed stops this instance's polling after recreation or
                // exit; the recreated instance resumes the same receipt, and
                // startOnce serialization keeps the POST from being resent.
                PlanTripClient.Draft draft = request.await(client,
                    () -> generation == requestGeneration && !isDestroyed()
                        && !Thread.currentThread().isInterrupted(),
                    stage -> runOnUiThread(() -> showStage(requestId, stage)));
                if (draft == null) return;
                finishPlan(generation, request.goal, draft.rows(), draft.route(),
                    draft.revision(), null, draft);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (OvsaClient.Failure failure) {
                finishPlan(generation, request.goal, null, null, null, planFailure(failure, true));
            } catch (IllegalArgumentException invalid) {
                finishPlan(generation, request.goal, null, null, null, "行程服务地址不正确。");
            } catch (java.io.IOException unreachable) {
                finishPlan(generation, request.goal, null, null, null, "暂时连不上行程服务。");
            }
        });
    }

    private boolean current(long generation) {
        return !isFinishing() && !isDestroyed() && generation == requestGeneration;
    }

    private void finishPlan(long generation, String text, ArrayList<PlanRow> formatted, ItineraryRoute route,
            String revision, String failure) {
        finishPlan(generation, text, formatted, route, revision, failure, null);
    }

    private void finishPlan(long generation, String text, ArrayList<PlanRow> formatted, ItineraryRoute route,
            String revision, String failure, PlanTripClient.Draft completedDraft) {
        runOnUiThread(() -> {
            if (!current(generation)) return;
            loading = false;
            planJob = null;
            taskStage = null;
            asyncDraft = null;
            asyncPlan = null;
            receiptProgress = null;
            receiptCheck = null;
            rows = formatted;
            plannedRoute = route;
            draftRevision = revision;
            clearDraftEditorRoads();
            draftEditorRoads = DraftEditorRoads.from(completedDraft);
            error = failure;
            // A newer draft typed while waiting wins over restoring
            // the failed preference (#757); blank-only input is not
            // a draft, so the preference still comes back for retry.
            if (failure != null
                    && PlannerInput.normalize(composer.getText().toString()).isEmpty())
                composer.setText(text);
            showBottom();
            // Finish this chat even when a later selection owns the map.
            // Publish while the map is in front too; only navigation is
            // conditional on this chat still being in the foreground.
            if (completedDraft != null && TripMapPreview.tryPublish(mapOwner, completedDraft)
                    && screenResumed) {
                startActivity(new Intent(this, com.example.travelguide.MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
        });
    }

    private static String planFailure(OvsaClient.Failure failure, boolean receipt) {
        // A missing planning endpoint (#252) is not a missing receipt:
        // nothing was accepted, so point at the service, not the ticket.
        if (failure.problem == OvsaClient.Problem.ENDPOINT_NOT_FOUND)
            return "行程服务没有提供规划接口，请检查服务地址。未重新发送。";
        if (failure.problem == OvsaClient.Problem.RECEIPT_UNKNOWN
                || (receipt && failure.status == 404))
            return "找不到上次回执，无法确认任务结果。未重新发送。";
        switch (failure.problem) {
            case BUSY: return "行程服务正忙，稍后再试。";
            case TIMED_OUT: return receipt ? "等待已超时，任务可能仍在执行。未重新发送。" : "这次规划超时了。";
            case STOPPED: return STOPPED_ERROR;
            case PLAN_UNAVAILABLE: return "这次无法规划出合适的行程，请调整地点或需求后再试。";
            case CANCELLED: return CANCELLED_ERROR;
            case UNAVAILABLE: return "行程服务暂时不可用，请稍后再试。";
            case INVALID_REPLY: return "行程返回不完整，请重试。";
            case INVALID_REQUEST: return "地点或偏好不符合要求。";
            default: return "暂时连不上行程服务。";
        }
    }

    private String loadingLabel() {
        if (asyncDraft == null) return waitText();
        MapDraftWire.NativeTask task = asyncDraft.nativeTask();
        String milestone = task == null ? null : "工单 " + task.id
            + (task.stage == MapDraftWire.Stage.CREATED ? " 已建立，等待 Worker 接手…" : " 的 Worker 已接手，等待行程草案…");
        if (receiptProgress == AsyncMapDraft.Progress.RECONNECTING) {
            String reconnect = "连接中断，正在查询同一回执…";
            return milestone == null ? reconnect : milestone + "\n" + reconnect;
        }
        if (milestone != null) return milestone;
        if (receiptProgress == AsyncMapDraft.Progress.ACCEPTED) return "已受理，等待行程草案…";
        return "正在提交行程请求…";
    }

    private static ArrayList<String> encodeRows(ArrayList<PlanRow> rows) {
        if (rows == null) return null;
        ArrayList<String> encoded = new ArrayList<>(rows.size());
        for (PlanRow row : rows) encoded.add(row.encode());
        return encoded;
    }

    private static ArrayList<PlanRow> decodeRows(ArrayList<String> stored) {
        if (stored == null) return null;
        ArrayList<PlanRow> decoded = new ArrayList<>(stored.size());
        for (String row : stored) decoded.add(PlanRow.decode(row));
        return decoded;
    }

    /** Plain plan text stored as the history snapshot, stop times kept (#457). */
    private String planText() {
        return PlanRow.historyText(rows);
    }

    /** Stop names with each stop's note and the recommended mode for the leg that follows it. */
    private static ArrayList<PlanRow> draftRows(MapDraftWire.Reply draft) {
        ArrayList<PlanRow> result = new ArrayList<>();
        List<ItineraryRoute.Stop> stops = draft.route.stops();
        for (int i = 0; i < stops.size(); i++) {
            result.add(PlanRow.stop(stops.get(i).name));
            String note = draft.stopNotes.get(i);
            if (note != null) result.add(PlanRow.tip("提示：" + note));
            if (i < draft.legs.size()) result.add(PlanRow.transport(legLine(draft.legs.get(i))));
        }
        return result;
    }

    private static String legLine(MapDraftWire.Leg leg) {
        String mode = "walk".equals(leg.mode) ? "步行"
            : "publicTransit".equals(leg.mode) ? "公共交通" : "打车";
        if ("ready".equals(leg.status)) {
            long minutes = Math.max(1, Math.round(leg.durationSeconds / 60.0));
            return "建议" + mode + " · 约 " + minutes + " 分钟";
        }
        return "建议" + mode + ("unavailable".equals(leg.status) ? " · 道路暂不可用" : " · 道路待确认");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EDIT_DRAFT || result != RESULT_OK || loading) return;
        ItineraryRoute edit = ItineraryRouteActivity.readDraftResult(data, draftRevision);
        if (edit == null) return;
        // Only legs the edit touched lose their label; a leg that stayed
        // adjacent in the same direction with unchanged coordinates keeps
        // its confirmed mode/duration, as its road does on the map (#148).
        rows = PlanRow.afterEdit(plannedRoute, rows, edit);
        if (draftEditorRoads != null) {
            draftEditorRoads.revokeHandoffs();
            draftEditorRoads = draftEditorRoads.afterEdit(edit);
        }
        plannedRoute = edit;
        if (pendingSaveFingerprint != null) {
            // A save of the pre-edit route may still be in flight (its
            // completion was dropped by recreation, which left editing
            // enabled). That operation keeps its captured route and
            // lands as itself; the edited route is a new save operation,
            // so its receipt can never be the old route's (#163).
            pendingSaveFingerprint = null;
            saveOperationId = java.util.UUID.randomUUID().toString();
        }
        // The map gets the same edited route (#123): changed legs lose their
        // old-direction road at once and are re-queried when the map shows
        // them. Cancelling returns above, leaving the drawn trip untouched.
        // The edit is bound to this session's draft revision (#328):
        // if another draft became the map's current trip meanwhile,
        // this edit switches to its own stops without borrowing that
        // draft's modes. After process death the restored revision
        // still lets the stops reach the map (#238).
        if (draftRevision != null) {
            mapOwner = TripMapPreview.claim(mapOwner);
            TripMapPreview.publishEdited(edit, draftRevision);
        }
        // Changed legs now show their pending road state in the session
        // too, not only on the map (#162).
        syncRoadRows();
        showBottom();
    }

    /**
     * Re-labels session rows from the retained map draft's leg results:
     * a changed leg's fresh road query resolves on the map page, and
     * returning here must show its mode and real duration (or the
     * explicit unavailable) instead of leaving the leg unlabelled
     * forever (#162). A preview that is not this route — or not this
     * session's draft revision (#422) — syncs nothing: another draft
     * over the same stops must not relabel this session on restore.
     */
    private void syncRoadRows() {
        if (plannedRoute == null || rows == null) return;
        // A pending leg may only promise 路线待查询 when this device
        // can really submit the query (#727): no configured AMap
        // Android key means no local query ever runs, and consent
        // cannot recover that; with a key but no consent, granting
        // it on the map page still starts the query.
        PlanRow.RoadQuery query = !AmapGate.hasConfiguredKey(this)
            ? PlanRow.RoadQuery.UNCONFIGURED
            : !AmapGate.hasConsent(this)
                ? PlanRow.RoadQuery.AWAITING_CONSENT
                : PlanRow.RoadQuery.QUEUED;
        ArrayList<PlanRow> synced = PlanRow.withRoadResults(
                plannedRoute, rows, TripMapPreview.retained(), draftRevision, query);
        if (synced != null) rows = synced;
    }

    private static ArrayList<PlanRow> planRows(OvsaClient.Plan plan, List<OvsaClient.Poi> source) {
        java.util.Map<String,String> names = new java.util.HashMap<>();
        for (OvsaClient.Poi p : source) names.put(p.id, p.name);
        ArrayList<PlanRow> output = new ArrayList<>();
        for (int i = 0; i < plan.stops.size(); i++) {
            OvsaClient.Stop stop = plan.stops.get(i);
            output.add(PlanRow.timedStop(stop.arrival + "–" + stop.departure, names.get(stop.placeId)));
            if (i < plan.legs.size()) {
                OvsaClient.Leg leg = plan.legs.get(i);
                String mode = leg.mode == OvsaClient.Transport.WALK ? "步行"
                    : leg.mode == OvsaClient.Transport.PUBLIC_TRANSIT ? "公共交通" : "打车";
                output.add(PlanRow.transport("建议" + mode + " · 约 " + leg.minutes + " 分钟"));
            }
        }
        for (String tip : plan.tips) output.add(PlanRow.tip("提示：" + tip));
        return output;
    }

    private void render() {
        progressLabel = null;
        send.setEnabled(canSubmit());
        replies.removeAllViews();
        // A draft adopted from the map (#849) has rows but no
        // request this instance ever received: show the draft, not
        // the hero, and no fabricated request bubble below.
        if (lastRequest == null && rows == null) {
            View hero = heroGreeting();
            replies.addView(hero);
            if (!heroEntered) {
                heroEntered = true;
                TravelUi.reveal(hero, TravelUi.STAGGER_STEP_MS);
            }
            return;
        }
        heroEntered = false;

        // Compact context card above the conversation once it starts.
        LinearLayout context = TravelUi.card(this);
        context.setPadding(dp(16), dp(12), dp(16), dp(12));
        context.addView(label("从地图带入", 13, ACCENT, true));
        add(context, label(contextTitle(), 15, INK, true), 4);
        // A draft that reordered or swapped stops is shown as the
        // current draft under its own label (#470), never folded
        // into the original input above. Divergence is stop
        // identity, not the display title (#758): a same-name swap
        // changes the trip while both titles read alike.
        String planned = plannedTitle();
        if (planned != null) {
            add(context, label("当前草案", 13, ACCENT, true), 10);
            add(context, label(planned, 15, INK, true), 4);
        }
        replies.addView(context);
        boolean newRequest = lastRequest != null
            && !lastRequest.equals(animatedRequest);
        if (newRequest) TravelUi.reveal(context);

        if (lastRequest != null) {
        TextView mine = TravelUi.text(this, lastRequest, 15, TravelUi.WHITE, false);
        mine.setBackground(TravelUi.fill(TravelUi.BLUE, TravelUi.dp(this, 20)));
        mine.setPadding(TravelUi.dp(this, 16), TravelUi.dp(this, 12), TravelUi.dp(this, 16), TravelUi.dp(this, 12));
        mine.setElevation(dp(2));
        LinearLayout.LayoutParams bubble = new LinearLayout.LayoutParams(-2, -2);
        bubble.topMargin = TravelUi.dp(this, 14);
        bubble.leftMargin = TravelUi.dp(this, 56);
        bubble.gravity = Gravity.END;
        replies.addView(mine, bubble);
        if (newRequest) {
            animatedRequest = lastRequest;
            TravelUi.bubbleIn(mine);
        }
        }

        // Assistant side: white card anchored left, narrower than the page.
        LinearLayout plan = TravelUi.card(this);
        LinearLayout.LayoutParams planSpace = new LinearLayout.LayoutParams(-1, -2);
        planSpace.topMargin = dp(12);
        planSpace.rightMargin = dp(32);
        if (loading || error != null || rows == null) {
            TextView status = label(loading ? loadingLabel() : (error == null ? "没有可显示的行程" : error),
                15, error == null ? INK : TravelUi.WARNING, true);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            if (loading) progressLabel = status;
            plan.addView(status);
            // The hint follows what the composer actually holds
            // (#757): a different draft typed while waiting is not
            // the failed preference, and must not be presented as
            // the retry text.
            // A plan the user deliberately stopped (or cancelled
            // waiting for) keeps its editable text but gets no
            // retry nudge (#853).
            String hint = error == null ? null
                : PlannerInput.failureHint(composer.getText().toString(), lastRequest,
                    STOPPED_ERROR.equals(error) || CANCELLED_ERROR.equals(error));
            if (hint != null) add(plan, label(hint, 13, MUTED, false), 5);
            replies.addView(plan, planSpace);
            String planState = loading ? "loading:" + lastRequest
                : "error:" + lastRequest + ":" + error;
            if (!planState.equals(animatedPlan)) {
                animatedPlan = planState;
                TravelUi.bubbleIn(plan);
            }
            return;
        }
        plan.addView(label(draftRevision == null ? "OVSA 行程建议" : "Vika 地图草案", 13, ACCENT, true));
        add(plan, label("行程安排", 17, INK, true), 4);
        if (draftRevision != null) add(plan, label("出行方式与道路状态见每段标注。", 13, MUTED, false), 6);
        // Vertical stop chain: numbered node, connector line, time badge.
        int stopNumber = 0;
        int stopTotal = 0;
        for (PlanRow row : rows)
            if (row.numbered()) stopTotal++;
        for (PlanRow row : rows) {
            String line = row.text();
            if (!row.numbered()) {
                LinearLayout detailRow = new LinearLayout(this);
                detailRow.addView(connector(), railSpace());
                TextView detail = label(line, 13, MUTED, false);
                LinearLayout.LayoutParams detailSpace = new LinearLayout.LayoutParams(0, -2, 1);
                detailSpace.leftMargin = dp(10);
                detailSpace.topMargin = dp(4);
                detailSpace.bottomMargin = dp(4);
                detailRow.addView(detail, detailSpace);
                plan.addView(detailRow);
            } else {
                stopNumber++;
                LinearLayout stop = new LinearLayout(this);
                LinearLayout rail = column();
                rail.setGravity(Gravity.CENTER_HORIZONTAL);
                TextView number = label(String.valueOf(stopNumber), 13, WHITE, true);
                number.setGravity(Gravity.CENTER);
                number.setBackground(round(ACCENT, 13));
                number.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                rail.addView(number, new LinearLayout.LayoutParams(dp(26), dp(26)));
                if (stopNumber < stopTotal) rail.addView(connector(),
                    new LinearLayout.LayoutParams(dp(2), 0, 1));
                stop.addView(rail, new LinearLayout.LayoutParams(dp(26), -1));
                LinearLayout info = column();
                String time = row.time();
                if (time != null) {
                    TextView badge = label(time, 13, ACCENT, true);
                    badge.setBackground(round(0x99d9ecec, 10));
                    badge.setPadding(dp(8), dp(2), dp(8), dp(2));
                    LinearLayout.LayoutParams badgeSpace = new LinearLayout.LayoutParams(-2, -2);
                    badgeSpace.bottomMargin = dp(4);
                    info.addView(badge, badgeSpace);
                }
                info.addView(label(line, 15, INK, true));
                LinearLayout.LayoutParams infoSpace = new LinearLayout.LayoutParams(0, -2, 1);
                infoSpace.leftMargin = dp(10);
                infoSpace.topMargin = dp(2);
                infoSpace.bottomMargin = dp(10);
                stop.addView(info, infoSpace);
                LinearLayout.LayoutParams stopSpace = new LinearLayout.LayoutParams(-1, -2);
                stopSpace.topMargin = dp(stopNumber == 1 ? 14 : 2);
                plan.addView(stop, stopSpace);
            }
        }
        var control = ItinerarySaveIdentity.control(currentFingerprint(),
            savedFingerprint, saving == null ? null : saving.fingerprint(),
            reconcilingSave, draftRevision != null);
        if (control.editVisible()) {
            Button edit = button("在地图上编辑", true);
            edit.setOnClickListener(v -> startActivityForResult(
                ItineraryRouteActivity.editDraft(this, plannedRoute, draftRevision, draftEditorRoads), EDIT_DRAFT));
            add(plan, edit, 12);
        }
        Button save = button(control.saveLabel(), true);
        save.setEnabled(control.saveEnabled());
        save.setOnClickListener(v -> saveCurrent());
        add(plan, save, 8);
        replies.addView(plan, planSpace);
        String planState = "rows:" + lastRequest + ":" + rows.hashCode();
        if (!planState.equals(animatedPlan)) {
            animatedPlan = planState;
            TravelUi.bubbleIn(plan);
        }
    }

    /** Empty state: hero cover greeting with suggestion chips over the gradient. */
    private View heroGreeting() {
        LinearLayout hero = column();
        android.graphics.drawable.GradientDrawable cover = TravelUi.hero();
        cover.setCornerRadius(dp(28));
        hero.setBackground(cover);
        hero.setElevation(dp(4));
        hero.setPadding(dp(22), dp(24), dp(22), dp(22));
        if (!places.isEmpty()) {
            hero.addView(label("从地图带入", 13, 0xccffffff, true));
            add(hero, label(String.join("  →  ", places), 15, WHITE, true), 6);
        }
        TextView greeting = TravelUi.heading(this, "今天想怎么逛？", 28);
        greeting.setTextColor(WHITE);
        add(hero, greeting, 20);
        String guidance = !hasPlannerEndpoint()
            ? "连接行程服务后再规划。"
            : places.isEmpty() ? "从出行页选好三个地点，再告诉我你的出行偏好。"
                : "告诉我出发时间、想逛多久，或希望少走些路。";
        add(hero, label(guidance, 15, 0xe6ffffff, false), 8);
        // Suggestion chips: glass pills on the cover, tap fills the composer.
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        for (String suggestion : new String[]{"半天，少走路", "上午出发，逛到傍晚", "顺路吃点东西", "避开人多的地方"}) {
            Button chip = new Button(this);
            chip.setText(suggestion);
            chip.setTextSize(13);
            TravelUi.soften(this, chip, 0x33ffffff, WHITE, 16);
            chip.setOnClickListener(v -> {
                composer.setText(suggestion);
                composer.setSelection(suggestion.length());
                composer.requestFocus();
            });
            LinearLayout.LayoutParams chipSpace = new LinearLayout.LayoutParams(-2, -2);
            chipSpace.rightMargin = dp(8);
            chips.addView(chip, chipSpace);
        }
        chipScroll.addView(chips);
        add(hero, chipScroll, 16);
        return hero;
    }

    private View connector() {
        View line = new View(this);
        line.setBackgroundColor(TravelUi.LINE);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return line;
    }

    private LinearLayout.LayoutParams railSpace() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(2), -1);
        params.leftMargin = dp(12);
        params.rightMargin = dp(12);
        return params;
    }

    /** Title of the plan as it currently stands: the (possibly edited) route wins over the original selection. */
    private String currentTitle() {
        return plannedRoute != null ? plannedRoute.title() : String.join(" · ", places);
    }

    /**
     * The 「从地图带入」 card records the places actually sent with the
     * request (#470). Editing the draft on the map changes the current
     * plan below, never this original input, so a swapped-in stop is
     * never presented as one the user originally selected.
     */
    private String contextTitle() {
        return String.join("  ·  ", places);
    }

    /**
     * 「当前草案」 title when the draft diverged from the submitted
     * places by id, coordinates or order (#758), else null. The
     * original side is the selected route; restored state without
     * it falls back to the submitted names and ids, coordinates
     * unknown.
     */
    private String plannedTitle() {
        if (plannedRoute == null) return null;
        List<DraftContext.Stop> planned = new ArrayList<>();
        for (ItineraryRoute.Stop stop : plannedRoute.stops())
            planned.add(new DraftContext.Stop(stop.id, stop.name,
                stop.longitude, stop.latitude));
        List<DraftContext.Stop> original = null;
        if (selectedRoute != null) {
            original = new ArrayList<>();
            for (ItineraryRoute.Stop stop : selectedRoute.stops())
                original.add(new DraftContext.Stop(stop.id, stop.name,
                    stop.longitude, stop.latitude));
        } else if (originalIds != null && originalIds.size() == places.size()) {
            original = new ArrayList<>();
            for (int i = 0; i < places.size(); i++)
                original.add(new DraftContext.Stop(originalIds.get(i),
                    places.get(i), Double.NaN, Double.NaN));
        }
        return DraftContext.plannedTitle(original, planned);
    }

    private String currentFingerprint() {
        // Identity text, not the stored snapshot: a road result landing
        // re-labels transport rows (#162) and must not un-save the plan
        // or turn it into a second trip (#192).
        return currentTitle() + "\n" + lastRequest + "\n" + PlanRow.identityText(rows)
            + (plannedRoute == null ? "" : "\n" + plannedRoute.toJson());
    }

    /**
     * After recreation, an accepted save may already have landed while its completion
     * callback was dropped with the old instance. Check the store before offering
     * 保存 again; if it has not landed yet, saveOnce still prevents a duplicate
     * row. The check is by this plan's save operation ID, never by content:
     * an identical trip from an earlier independent plan is not this save.
     */
    private void reconcilePendingSave() {
        String pending = pendingSaveFingerprint;
        String operationId = saveOperationId;
        if (pending == null || operationId == null || pending.equals(savedFingerprint) || rows == null
                || !pending.equals(currentFingerprint())) return;
        reconcilingSave = true;
        render();
        historyIo.execute(() -> {
            boolean stored;
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                stored = store.containsOperation(operationId);
            } catch (RuntimeException error) {
                stored = false;
            }
            boolean found = stored;
            runOnUiThread(() -> {
                reconcilingSave = false;
                if (isFinishing() || isDestroyed()) return;
                if (found && pending.equals(pendingSaveFingerprint)
                        && pending.equals(currentFingerprint())) {
                    savedFingerprint = pending;
                    pendingSaveFingerprint = null;
                }
                render();
            });
        });
    }

    private void saveCurrent() {
        if (!canSubmit()) return;
        long generation = requestGeneration;
        // An adopted draft (#849) has no request text; the stored
        // preferences stay honestly empty rather than invented.
        String request = lastRequest == null ? "" : lastRequest;
        String title = currentTitle();
        // Snapshot results already accepted for this draft at tap time (#795).
        syncRoadRows();
        String plan = planText();
        ItineraryRoute route = plannedRoute;
        String fingerprint = currentFingerprint();
        // Plans restored without an ID (older saved state) mint one here and
        // keep it, so retries of this save still dedupe against themselves.
        if (saveOperationId == null) saveOperationId = java.util.UUID.randomUUID().toString();
        String operationId = saveOperationId;
        pendingSaveFingerprint = fingerprint;
        var app = getApplicationContext();
        var result = CompletableFuture.supplyAsync(() -> {
            try (DeviceItineraryStore store = new DeviceItineraryStore(app)) {
                return store.saveOnce(operationId, title, request, plan, false, route);
            }
        }, historyIo);
        observeSave(new SaveWrite(operationId, fingerprint, result), generation);
    }

    private void observeSave(SaveWrite write, long generation) {
        saving = write;
        render();
        write.result().whenComplete((result, failure) -> runOnUiThread(() -> {
            if (!current(generation) || saving != write) return;
            saving = null;
            pendingSaveFingerprint = null;
            String message;
            if (failure != null) {
                message = "暂时无法保存行程，请重试。";
            } else if (result.isSaved()) {
                savedFingerprint = write.fingerprint();
                message = "行程已保存到「我的」。";
            } else {
                // A conflict belongs to other content. Only an explicit
                // retry gets a fresh operation ID.
                saveOperationId = java.util.UUID.randomUUID().toString();
                message = "这次内容还没有保存，请再点一次保存。";
            }
            // Render the current controls, not the ones captured at tap (#251).
            render();
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }));
    }

    private String waitText() {
        if (taskStage == null) return "正在规划…";
        return taskStage.endsWith(" started") ? "工单已开始规划…" : "行程工单已创建…";
    }
    private void showStage(long requestId, String stage) {
        if (!loading || sequence != requestId || isDestroyed() || stage.equals(taskStage)) return;
        if (taskStage != null && (taskStage.endsWith(" started")
                || !stage.startsWith(taskStage.substring(0,taskStage.indexOf(' ')) + " "))) return;
        taskStage = stage;
        if (progressLabel != null) progressLabel.setText(waitText());
    }
    private void cancelPlanWork() {
        ++sequence;
        if (planJob != null) planJob.cancel(true);
        planJob = null;
        loading = false;
        taskStage = null;
    }
    @Override protected void onResume() {
        super.onResume();
        screenResumed = true;
        TripMapPreview.observeRoadResults(roadRefresh);
        refreshRoadRows();
    }
    // Catch up on return (#162), then also when a query finishes while
    // the conversation stays visible (#795). Never consume the map handoff.
    private void refreshRoadRows() {
        if (!screenResumed || isFinishing() || isDestroyed()) return;
        ArrayList<PlanRow> before = rows;
        syncRoadRows();
        if (rows != before && rows != null) render();
    }
    @Override protected void onPause() {
        screenResumed = false;
        TripMapPreview.unobserveRoadResults(roadRefresh);
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (asyncPlan != null && stageObserver != null)
            asyncPlan.clearStageListener(stageObserver);
        requestGeneration++;
        if (receiptCheck != null) receiptCheck.cancel(true);
        cancelPlanWork();
        historyIo.shutdown(); // Explicitly accepted saves may finish after leaving chat.
        planIo.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout column() {
        return TravelUi.column(this);
    }

    private void add(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = TravelUi.dp(this, gap);
        parent.addView(child, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        return TravelUi.text(this, text, size, color, bold);
    }



    private Button button(String text, boolean filled) {
        return TravelUi.button(this, text, filled);
    }

    private GradientDrawable round(int color, int radius) {
        return TravelUi.fill(color, dp(radius));
    }

    private int dp(int value) {
        return TravelUi.dp(this, value);
    }
}
