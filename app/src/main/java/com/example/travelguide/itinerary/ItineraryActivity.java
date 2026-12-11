package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.widget.Toast;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.BuildConfig;
import com.example.travelguide.R;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

public final class ItineraryActivity extends Activity {
    private static final String PLACES = "itinerary_places";
    private static final String IDS = "itinerary_ids";
    private static final String SELECTED_ROUTE = "itinerary_selected_route";
    private static final String PLANNED_ROUTE = "itinerary_planned_route";
    private static final String PLAN = "displayed_plan";
    private static final String REVISION = "draft_revision";
    private static final int EDIT_DRAFT = 36;
    private static final String DEMO = "is_demo_plan";
    private static final String ERROR = "request_error";
    private static final String REQUEST = "requested_preferences";
    private static final String SAMPLE_PLACES = "sample_places";
    private static final String SAVED = "saved_fingerprint";
    private static final String DRAFT = "draft_preferences";
    private static final List<String> SAMPLE = Arrays.asList("西湖", "灵隐寺", "龙井村");
    private static final String SAMPLE_REQUEST = "我有半天，想少走路，顺路吃点东西。";
    private static final int INK = TravelUi.INK;
    private static final int MUTED = TravelUi.SECONDARY;
    private static final int ACCENT = TravelUi.BLUE;
    private static final int TINT = TravelUi.PALE_BLUE;
    private static final int PANEL = TravelUi.PANEL;

    private static final String[] SLOTS = {"09:00", "10:30", "12:00"};
    private final ExecutorService historyIo = Executors.newSingleThreadExecutor();
    private final ExecutorService planIo = Executors.newSingleThreadExecutor();
    private ArrayList<String> rows;
    private ArrayList<String> originalIds;
    private boolean loading, demoPlan;
    private String error;
    private final String endpoint = BuildConfig.OVSA_ITINERARY_URL.trim();
    private final String draftEndpoint = BuildConfig.OVSA_MAP_DRAFT_URL.trim();
    private volatile long requestGeneration;
    private String draftRevision;
    private AsyncMapDraft asyncDraft;
    private Future<?> receiptCheck;
    private AsyncMapDraft.Progress receiptProgress;
    private LinearLayout replies;
    private ScrollView conversation;
    private EditText composer;
    private ImageButton send;
    private List<String> places;
    private boolean samplePlaces;
    private String lastRequest;
    private ItineraryRoute selectedRoute, plannedRoute;
    private String savedFingerprint;

    public static void chooseFrom(Activity from, List<String> names, List<String> ids,
            List<ItineraryRoute.Stop> coordinateCandidates) {
        ArrayList<String> options = new ArrayList<>(), originals = new ArrayList<>();
        boolean paired = ids != null && names != null && ids.size() == names.size();
        if (names != null) for (int i = 0; i < names.size() && options.size() < 30; i++) {
            if (names.get(i) == null || names.get(i).trim().isEmpty()) continue;
            options.add(names.get(i));
            originals.add(paired ? ids.get(i) : null);
        }
        if (options.isEmpty()) {
            new AlertDialog.Builder(from).setTitle("还没有可选地点")
                .setMessage("先搜索或收藏地点，或者看看本地示例。")
                .setNegativeButton("返回", null)
                .setPositiveButton("看示例", (d, w) -> from.startActivity(chatIntent(from, new ArrayList<>(), null, null)))
                .show();
            return;
        }
        LinkedHashSet<Integer> chosen = new LinkedHashSet<>();
        AlertDialog dialog = new AlertDialog.Builder(from)
            .setTitle("选择 1 至 3 个地点")
            .setMultiChoiceItems(options.toArray(new String[0]), null, (d, index, checked) -> {
                AlertDialog shown = (AlertDialog) d;
                if (!checked) chosen.remove(index);
                else if (chosen.size() < 3) chosen.add(index);
                else shown.getListView().setItemChecked(index, false);
                shown.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!chosen.isEmpty());
            })
            .setNegativeButton("取消", null)
            .setPositiveButton("去排行程", (d, w) -> {
                ArrayList<String> picked = new ArrayList<>(), pickedIds = new ArrayList<>();
                for (int index : chosen) {
                    picked.add(options.get(index));
                    pickedIds.add(originals.get(index));
                }
                from.startActivity(chatIntent(from, picked, pickedIds, coordinateCandidates));
            }).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    // Reuse the existing chat page when there is one; the explicit PLACES
    // extra (possibly empty for the sample) marks a deliberate new selection,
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

    private static ArrayList<String> normalize(List<String> input, int maxPlaces) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        if (input != null) for (String item : input) {
            if (item == null || item.trim().isEmpty()) continue;
            String name = item.trim();
            names.add(name.substring(0, name.offsetByCodePoints(0, Math.min(80, name.codePointCount(0, name.length())))));
            if (names.size() >= maxPlaces) break;
        }
        return new ArrayList<>(names);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ArrayList<String> restored = state == null ? null
            : normalize(state.getStringArrayList(PLACES), 3);
        ArrayList<String> selected = restored != null && !restored.isEmpty() ? restored
            : normalize(getIntent().getStringArrayListExtra(PLACES), 3);
        samplePlaces = state != null && state.containsKey(SAMPLE_PLACES)
            ? state.getBoolean(SAMPLE_PLACES) : selected.isEmpty();
        places = samplePlaces ? SAMPLE : selected;
        originalIds = getIntent().getStringArrayListExtra(IDS);
        selectedRoute = ItineraryRoute.parse(getIntent().getStringExtra(SELECTED_ROUTE));
        LinearLayout page = column();
        LinearLayout bar = column();
        bar.setBackgroundColor(TravelUi.BACKGROUND);
        bar.setPadding(dp(18), dp(8), dp(18), dp(8));
        bar.addView(TravelUi.heading(this, "AI 行程", 22));
        if (usesOfflineExample()) bar.addView(label("离线示例", 12, MUTED, false));
        page.addView(bar);
        TravelUi.separator(this, page);

        conversation = new ScrollView(this);
        conversation.setFillViewport(true);
        conversation.setClipToPadding(false);
        replies = TravelUi.column(this);
        replies.setPadding(TravelUi.dp(this, 18), TravelUi.dp(this, 12), TravelUi.dp(this, 18), TravelUi.dp(this, 16));
        conversation.addView(replies);
        page.addView(conversation, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = TravelUi.column(this);
        bottom.setPadding(dp(16), dp(4), dp(16), dp(5));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        composer = new EditText(this);
        composer.setHint("说说你的偏好");
        composer.setTextSize(16);
        composer.setTextColor(INK);
        composer.setHintTextColor(MUTED);
        composer.setSingleLine(true);
        composer.setImeOptions(EditorInfo.IME_ACTION_SEND);
        composer.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        composer.setPadding(dp(14), dp(10), dp(14), dp(10));
        composer.setBackground(TravelUi.outline(this, PANEL, 24));
        composer.setMinimumHeight(dp(48));
        controls.addView(composer, new LinearLayout.LayoutParams(0, -2, 1));
        send = TravelUi.iconButton(this, R.drawable.ico_send, "发送", ACCENT, TravelUi.ON_ACTION);
        LinearLayout.LayoutParams sendSpace = new LinearLayout.LayoutParams(dp(48), dp(48));
        sendSpace.setMarginStart(dp(8));
        controls.addView(send, sendSpace);
        bottom.addView(controls);
        page.addView(bottom);
        View tabs = TravelUi.tabs(this, TravelUi.Tab.CHAT);
        TravelUi.dock(this, page, tabs);
        TravelUi.inset(this, page, tabs);
        send.setOnClickListener(v -> submit());
        composer.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            submit();
            return true;
        });
        page.setFocusableInTouchMode(true);
        setContentView(page);
        page.requestFocus();
        if (state != null) {
            lastRequest = state.getString(REQUEST);
            rows = state.getStringArrayList(PLAN);
            demoPlan = state.getBoolean(DEMO);
            if (!demoPlan) plannedRoute = ItineraryRoute.parse(state.getString(PLANNED_ROUTE));
            if (plannedRoute != null) draftRevision = state.getString(REVISION);
            error = state.getString(ERROR);
            savedFingerprint = state.getString(SAVED);
            composer.setText(state.getString(DRAFT, ""));
        }
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof AsyncMapDraft && lastRequest != null
                && lastRequest.equals(((AsyncMapDraft) retained).goal)) {
            resumeDraftReceipt((AsyncMapDraft) retained);
        } else render();
    }

    @Override public Object onRetainNonConfigurationInstance() {
        // Receipts live in this process only; do not put them into the saved Bundle.
        return asyncDraft;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A tab switch reuses this page with no PLACES extra: keep the
        // conversation exactly as it was. Only an explicit new selection
        // from the map/list (or the sample) replaces the places.
        if (!intent.hasExtra(PLACES)) return;
        setIntent(intent);
        ArrayList<String> selected = normalize(intent.getStringArrayListExtra(PLACES), 3);
        samplePlaces = selected.isEmpty();
        places = samplePlaces ? SAMPLE : selected;
        originalIds = intent.getStringArrayListExtra(IDS);
        selectedRoute = ItineraryRoute.parse(intent.getStringExtra(SELECTED_ROUTE));
        requestGeneration++;
        if (receiptCheck != null) receiptCheck.cancel(true);
        asyncDraft = null;
        receiptCheck = null;
        receiptProgress = null;
        loading = false;
        lastRequest = null;
        draftRevision = null;
        plannedRoute = null;
        rows = null;
        error = null;
        savedFingerprint = null;
        composer.setText("");
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(PLACES, new ArrayList<>(places));
        state.putBoolean(SAMPLE_PLACES, samplePlaces);
        state.putString(REQUEST, lastRequest);
        state.putString(REVISION, draftRevision);
        state.putString(SAVED, savedFingerprint);
        state.putStringArrayList(PLAN, rows);
        state.putBoolean(DEMO, demoPlan);
        if (plannedRoute != null) state.putString(PLANNED_ROUTE, plannedRoute.toJson());
        state.putString(ERROR, asyncDraft != null ? "此设备已无法继续查询上次回执，未重新发送。"
            : loading ? "请求已中断，请重试。" : error);
        String input = composer.getText().toString();
        state.putString(DRAFT, loading && asyncDraft == null && input.isEmpty() ? lastRequest : input);
        super.onSaveInstanceState(state);
    }

    private void submit() {
        String text = composer.getText().toString().trim();
        if (text.isEmpty()) {
            composer.setError("先写一句偏好");
            return;
        }
        if (usesOfflineExample()) showDemo(text);
        else requestPlan(text);
    }

    private void showDemo(String text) {
        if (loading) return;
        begin(text);
        demoPlan = true;
        rows = new ArrayList<>();
        for (int i = 0; i < places.size(); i++)
            rows.add(SLOTS[i] + "   " + (i + 1) + ". " + places.get(i));
        showBottom();
    }

    private void begin(String text) {
        lastRequest = text;
        draftRevision = null;
        savedFingerprint = null;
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

    private void requestPlan(String text) {
        if (loading) return;
        boolean nativeDraft = !draftEndpoint.isEmpty();
        ItineraryRoute selected = selectedRoute;
        if (nativeDraft && selected == null) {
            composer.setError("先从出行页选择带坐标的地图地点");
            return;
        }
        if (nativeDraft && BuildConfig.OVSA_ASYNC_MAP_DRAFT) {
            begin(text);
            resumeDraftReceipt(new AsyncMapDraft(selected, text));
            return;
        }
        List<OvsaClient.Poi> pois = new ArrayList<>();
        if (!nativeDraft) {
            if (places.size() != 3 || originalIds == null || originalIds.size() != 3) {
                composer.setError("先在出行页选择 3 个地点");
                return;
            }
            try {
                for (int i = 0; i < 3; i++) pois.add(new OvsaClient.Poi(originalIds.get(i), places.get(i)));
            } catch (IllegalArgumentException error) {
                composer.setError("所选地点缺少原始标识，请重新选择。");
                return;
            }
        }
        begin(text);
        long generation = ++requestGeneration;
        loading = true;
        demoPlan = false;
        showBottom();
        planIo.execute(() -> {
            if (generation != requestGeneration) return; // Do not send plans already replaced while queued.
            ArrayList<String> formatted = null;
            ItineraryRoute route = null;
            String revision = null, failure = null;
            try {
                if (nativeDraft) {
                    MapDraftWire.Reply draft = OvsaClient.forMapDraft(draftEndpoint, BuildConfig.DEBUG)
                        .planMapDraft(selected, text);
                    route = draft.route;
                    revision = draft.revision;
                    formatted = draftRows(route);
                    for (String note : draft.notes) formatted.add("提示：" + note);
                } else {
                    OvsaClient client = endpoint.startsWith("http://")
                        ? OvsaClient.forDemo(endpoint, BuildConfig.DEBUG) : OvsaClient.forHttps(endpoint);
                    OvsaClient.Plan plan = client.plan(pois, text);
                    formatted = planRows(plan, pois);
                    if (selected != null) {
                        List<String> ordered = new ArrayList<>();
                        for (OvsaClient.Stop stop : plan.stops) ordered.add(stop.placeId);
                        route = ItineraryRoute.ordered(selected.stops(), ordered);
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
        demoPlan = false;
        error = null;
        showBottom();
        receiptCheck = planIo.submit(() -> {
            if (generation != requestGeneration) return;
            try {
                var client = OvsaClient.forMapDraft(draftEndpoint, BuildConfig.DEBUG);
                var draft = request.await(client,
                    () -> generation == requestGeneration && !Thread.currentThread().isInterrupted(),
                    progress -> runOnUiThread(() -> {
                        if (!current(generation) || asyncDraft != request || receiptProgress == progress) return;
                        receiptProgress = progress;
                        showBottom();
                    }));
                if (draft == null) return;
                ArrayList<String> formatted = draftRows(draft.route);
                for (String note : draft.notes) formatted.add("提示：" + note);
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

    private boolean current(long generation) {
        return !isFinishing() && !isDestroyed() && generation == requestGeneration;
    }

    private void finishPlan(long generation, String text, ArrayList<String> formatted, ItineraryRoute route,
            String revision, String failure) {
        runOnUiThread(() -> {
            if (!current(generation)) return;
            loading = false;
            asyncDraft = null;
            receiptProgress = null;
            receiptCheck = null;
            rows = formatted;
            plannedRoute = route;
            draftRevision = revision;
            error = failure;
            if (failure != null && composer.length() == 0) composer.setText(text);
            showBottom();
        });
    }

    private static String planFailure(OvsaClient.Failure failure, boolean receipt) {
        if (receipt && failure.status == 404) return "找不到上次回执，无法确认任务结果。未重新发送。";
        switch (failure.problem) {
            case BUSY: return "行程服务正忙，稍后再试。";
            case TIMED_OUT: return receipt ? "等待已超时，任务可能仍在执行。未重新发送。" : "这次规划超时了。";
            case INVALID_REPLY: return "行程返回不完整，请重试。";
            case INVALID_REQUEST: return "地点或偏好不符合要求。";
            default: return "暂时连不上行程服务。";
        }
    }

    private String loadingLabel() {
        if (asyncDraft == null) return "正在规划…";
        if (receiptProgress == AsyncMapDraft.Progress.ACCEPTED) return "已受理，等待行程草案…";
        if (receiptProgress == AsyncMapDraft.Progress.RECONNECTING) return "连接中断，正在查询同一回执…";
        return "正在提交行程请求…";
    }

    private static ArrayList<String> draftRows(ItineraryRoute route) {
        ArrayList<String> result = new ArrayList<>();
        for (ItineraryRoute.Stop stop : route.stops()) result.add(stop.name);
        return result;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EDIT_DRAFT || result != RESULT_OK || loading) return;
        ItineraryRoute edit = ItineraryRouteActivity.readDraftResult(data, draftRevision);
        if (edit == null) return;
        plannedRoute = edit;
        // Recommendations for the original order are no longer current.
        rows = draftRows(edit);
        showBottom();
    }

    private static ArrayList<String> planRows(OvsaClient.Plan plan, List<OvsaClient.Poi> source) {
        java.util.Map<String,String> names = new java.util.HashMap<>();
        for (OvsaClient.Poi p : source) names.put(p.id, p.name);
        ArrayList<String> output = new ArrayList<>();
        for (int i = 0; i < plan.stops.size(); i++) {
            OvsaClient.Stop stop = plan.stops.get(i);
            output.add(stop.arrival + "–" + stop.departure + "   " + names.get(stop.placeId));
            if (i < plan.legs.size()) {
                OvsaClient.Leg leg = plan.legs.get(i);
                String mode = leg.mode == OvsaClient.Transport.WALK ? "步行"
                    : leg.mode == OvsaClient.Transport.PUBLIC_TRANSIT ? "公共交通" : "打车";
                output.add("建议" + mode + " · 约 " + leg.minutes + " 分钟");
            }
        }
        for (String tip : plan.tips) output.add("提示：" + tip);
        return output;
    }

    private boolean usesOfflineExample() {
        return endpoint.isEmpty() && draftEndpoint.isEmpty();
    }

    private void showOpening() {
        TextView greeting = label("今天想怎么逛？", 16, INK, true);
        greeting.setPadding(dp(13), dp(11), dp(13), dp(11));
        greeting.setBackground(round(PANEL, 15));
        LinearLayout.LayoutParams opening = new LinearLayout.LayoutParams(-2, -2);
        opening.topMargin = dp(8);
        replies.addView(greeting, opening);

        if (!usesOfflineExample()) {
            String guidance = !samplePlaces ? "说说出发时间，或想少走些路。"
                : draftEndpoint.isEmpty() ? "先从地图选三个地点。" : "先从地图选一到三个地点。";
            add(replies, label(guidance, 14, MUTED, false), 7);
        }
        Button example = new Button(this);
        example.setText("试试半日游示例");
        TravelUi.soften(this, example, 0x00ffffff, ACCENT, 18);
        example.setTextSize(14);
        example.setOnClickListener(v -> showDemo(SAMPLE_REQUEST));
        LinearLayout.LayoutParams shortcut = new LinearLayout.LayoutParams(-2, -2);
        shortcut.topMargin = dp(4);
        replies.addView(example, shortcut);
    }

    private void render() {
        send.setEnabled(!loading);
        replies.removeAllViews();
        if (!samplePlaces) {
            TextView context = label("已选地点 · " + String.join(" · ", places), 13, MUTED, false);
            add(replies, context, 2);
        }
        if (lastRequest == null) {
            showOpening();
            return;
        }

        TextView mine = TravelUi.text(this, lastRequest, 15, INK, false);
        mine.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, TravelUi.dp(this, 16)));
        mine.setPadding(TravelUi.dp(this, 14), TravelUi.dp(this, 12), TravelUi.dp(this, 14), TravelUi.dp(this, 12));
        LinearLayout.LayoutParams bubble = new LinearLayout.LayoutParams(-2, -2);
        bubble.topMargin = TravelUi.dp(this, 14);
        bubble.gravity = Gravity.END;
        mine.setMaxWidth(TravelUi.dp(this, 280));
        replies.addView(mine, bubble);

        LinearLayout plan = panel(PANEL);
        if (loading || error != null || rows == null) {
            TextView status = label(loading ? loadingLabel() : (error == null ? "没有可显示的行程" : error),
                16, error == null ? INK : TravelUi.WARNING, true);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            plan.addView(status);
            if (error != null && composer.length() > 0) {
                add(plan, label("你的偏好还在输入框里。", 14, MUTED, false), 5);
            }
            add(replies, plan, 13);
            return;
        }
        plan.addView(label(demoPlan ? "离线示例" : draftRevision == null ? "OVSA 行程建议" : "Vika 地图草案", 12, ACCENT, true));
        add(plan, label(demoPlan ? "半日游" : "行程安排", 21, INK, true), 6);
        if (demoPlan) add(plan, label("示例路线，不含实时用时。", 13, MUTED, false), 6);
        else if (draftRevision != null) add(plan, label("高德道路与用时未随草案返回。", 13, MUTED, false), 6);
        int stopNumber = 0;
        for (String line : rows) {
            if (line.startsWith("建议") || line.startsWith("提示：")) {
                TextView detail = label(line, 14, MUTED, false);
                detail.setPadding(dp(33), 0, 0, 0);
                add(plan, detail, 5);
            } else {
                LinearLayout stop = new LinearLayout(this);
                stop.setGravity(Gravity.CENTER_VERTICAL);
                stopNumber++;
                TextView number = label(demoPlan ? "•" : String.valueOf(stopNumber), 13, ACCENT, true);
                number.setGravity(Gravity.CENTER);
                number.setBackground(round(TINT, 11));
                number.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                stop.addView(number, new LinearLayout.LayoutParams(dp(24), dp(24)));
                TextView label = label(line, 16, INK, true);
                LinearLayout.LayoutParams info = new LinearLayout.LayoutParams(0, -2, 1);
                info.leftMargin = dp(9);
                stop.addView(label, info);
                add(plan, stop, 11);
            }
        }
        boolean alreadySaved = currentFingerprint().equals(savedFingerprint);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView savedHint = label("已保存", 13, MUTED, false);
        savedHint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        savedHint.setVisibility(alreadySaved ? View.VISIBLE : View.GONE);
        actions.addView(savedHint);

        ImageButton edit = null;
        if (draftRevision != null && !alreadySaved) {
            edit = TravelUi.iconButton(this, R.drawable.ico_edit_map, "在地图上编辑", 0, ACCENT);
            edit.setOnClickListener(v -> startActivityForResult(
                ItineraryRouteActivity.editDraft(this, plannedRoute, draftRevision), EDIT_DRAFT));
            actions.addView(edit, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        ImageButton save = TravelUi.iconButton(this, alreadySaved ? R.drawable.ico_done : R.drawable.ico_bookmark,
            alreadySaved ? "行程已保存" : "保存行程", 0, ACCENT);
        save.setEnabled(!alreadySaved);
        ImageButton editControl = edit;
        save.setOnClickListener(v -> saveCurrent(save, editControl, savedHint));
        actions.addView(save, new LinearLayout.LayoutParams(dp(48), dp(48)));
        add(plan, actions, 5);
        add(replies, plan, 13);
    }

    private String currentFingerprint() {
        return String.join(" · ", places) + "\n" + lastRequest + "\n" + String.join("\n", rows)
            + (plannedRoute == null ? "" : "\n" + plannedRoute.toJson());
    }

    private void saveCurrent(ImageButton entry, ImageButton edit, TextView savedHint) {
        entry.setEnabled(false);
        if (edit != null) edit.setEnabled(false);
        long generation = requestGeneration;
        String request = lastRequest;
        String title = String.join(" · ", places);
        String plan = String.join("\n", rows);
        boolean demo = demoPlan;
        ItineraryRoute route = plannedRoute;
        String fingerprint = currentFingerprint();
        historyIo.execute(() -> {
            boolean done = false;
            String status = "行程已保存到「我的」。";
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                store.save(title, request, plan, demo, route);
                done = true;
            } catch (RuntimeException error) {
                status = "暂时无法保存行程，请重试。";
            }
            boolean saved = done;
            String message = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != requestGeneration) return;
                if (saved) {
                    savedFingerprint = fingerprint;
                    entry.setImageResource(R.drawable.ico_done);
                    TravelUi.describeAction(entry, "行程已保存");
                    savedHint.setVisibility(View.VISIBLE);
                    entry.setEnabled(false);
                    if (edit != null) edit.setVisibility(View.GONE);
                } else {
                    entry.setEnabled(true);
                    if (edit != null) edit.setEnabled(true);
                }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        });
    }

    @Override protected void onDestroy() {
        requestGeneration++;
        historyIo.shutdown(); // Explicitly accepted saves may finish after leaving chat.
        planIo.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout column() {
        return TravelUi.column(this);
    }

    private LinearLayout panel(int color) {
        LinearLayout view = TravelUi.column(this);
        view.setBackground(TravelUi.fill(color, TravelUi.dp(this, 18)));
        view.setPadding(TravelUi.dp(this, 16), TravelUi.dp(this, 15), TravelUi.dp(this, 16), TravelUi.dp(this, 15));
        return view;
    }

    private void add(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = TravelUi.dp(this, gap);
        parent.addView(child, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        return TravelUi.text(this, text, size, color, bold);
    }



    private GradientDrawable round(int color, int radius) {
        return TravelUi.fill(color, dp(radius));
    }

    private int dp(int value) {
        return TravelUi.dp(this, value);
    }
}
