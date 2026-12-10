package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.widget.Toast;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.BuildConfig;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

public final class ItineraryActivity extends Activity {
    private static final String PLACES = "itinerary_places";
    private static final String IDS = "itinerary_ids";
    private static final String PLAN = "displayed_plan";
    private static final String DEMO = "is_demo_plan";
    private static final String ERROR = "request_error";
    private static final String REQUEST = "requested_preferences";
    private static final String SAMPLE_PLACES = "sample_places";
    private static final String SAVED = "saved_fingerprint";
    private static final String DRAFT = "draft_preferences";
    private static final List<String> SAMPLE = Arrays.asList("西湖", "灵隐寺", "龙井村");
    private static final String SAMPLE_REQUEST = "我有半天，想少走路，顺路吃点东西。";

    private static final String[] SLOTS = {"09:00", "10:30", "12:00"};
    private final ExecutorService historyIo = Executors.newSingleThreadExecutor();
    private final ExecutorService planIo = Executors.newSingleThreadExecutor();
    private ArrayList<String> rows;
    private ArrayList<String> originalIds;
    private boolean loading, demoPlan;
    private String error;
    private final String endpoint = BuildConfig.OVSA_ITINERARY_URL.trim();
    private LinearLayout replies;
    private ScrollView conversation;
    private EditText composer;
    private List<String> places;
    private boolean samplePlaces;
    private String lastRequest;
    private String savedFingerprint;

    public static void chooseFrom(Activity from, List<String> names, List<String> ids) {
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
                .setPositiveButton("看示例", (d, w) -> from.startActivity(chatIntent(from, new ArrayList<>(), null)))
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
                from.startActivity(chatIntent(from, picked, pickedIds));
            }).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    // Reuse the existing chat page when there is one; the explicit PLACES
    // extra (possibly empty for the sample) marks a deliberate new selection,
    // unlike a tab switch, which carries no extra and must keep the state.
    private static Intent chatIntent(Activity from, ArrayList<String> picked, ArrayList<String> pickedIds) {
        Intent intent = new Intent(from, ItineraryActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putStringArrayListExtra(PLACES, picked);
        if (pickedIds != null) intent.putStringArrayListExtra(IDS, pickedIds);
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
        LinearLayout page = TravelUi.column(this);
        TravelUi.inset(this, page);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(TravelUi.dp(this, 12), TravelUi.dp(this, 6), TravelUi.dp(this, 16), TravelUi.dp(this, 6));
        Button back = TravelUi.button(this, "‹", false);
        back.setContentDescription("返回");
        back.setMinWidth(TravelUi.dp(this, 48));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(TravelUi.dp(this, 48), TravelUi.dp(this, 48)));
        TextView title = TravelUi.text(this, "AI 行程", 21, TravelUi.INK, true);
        title.setPadding(TravelUi.dp(this, 12), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView mode = TravelUi.text(this, endpoint.isEmpty() ? "本地示例" : "OVSA", 12, TravelUi.BLUE, true);
        mode.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, TravelUi.dp(this, 15)));
        mode.setPadding(TravelUi.dp(this, 12), TravelUi.dp(this, 7), TravelUi.dp(this, 12), TravelUi.dp(this, 7));
        bar.addView(mode);
        page.addView(bar);

        conversation = new ScrollView(this);
        conversation.setFillViewport(true);
        conversation.setClipToPadding(false);
        replies = TravelUi.column(this);
        replies.setPadding(TravelUi.dp(this, 18), TravelUi.dp(this, 12), TravelUi.dp(this, 18), TravelUi.dp(this, 16));
        conversation.addView(replies);
        page.addView(conversation, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = TravelUi.column(this);
        bottom.setBackgroundColor(TravelUi.WHITE);
        bottom.setPadding(TravelUi.dp(this, 16), TravelUi.dp(this, 8), TravelUi.dp(this, 16), TravelUi.dp(this, 12));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        composer = new EditText(this);
        composer.setHint("说说你的偏好");
        composer.setTextSize(16);
        composer.setSingleLine(true);
        composer.setImeOptions(EditorInfo.IME_ACTION_SEND);
        composer.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        composer.setPadding(TravelUi.dp(this, 14), TravelUi.dp(this, 10), TravelUi.dp(this, 14), TravelUi.dp(this, 10));
        composer.setBackground(TravelUi.fill(TravelUi.BACKGROUND, TravelUi.dp(this, 16)));
        controls.addView(composer, new LinearLayout.LayoutParams(0, TravelUi.dp(this, 50), 1));
        Button send = TravelUi.button(this, "发送", true);
        LinearLayout.LayoutParams sendSpace = new LinearLayout.LayoutParams(TravelUi.dp(this, 70), TravelUi.dp(this, 50));
        sendSpace.leftMargin = TravelUi.dp(this, 8);
        controls.addView(send, sendSpace);
        bottom.addView(controls);
        if (endpoint.isEmpty()) {
            TextView foot = TravelUi.text(this, "当前只预览页面，不调用 OVSA 或高德路线接口", 11, TravelUi.SECONDARY, false);
            foot.setGravity(Gravity.CENTER);
            add(bottom, foot, 7);
        }
        page.addView(bottom);
        page.addView(TravelUi.tabs(this, TravelUi.Tab.CHAT));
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
            error = state.getString(ERROR);
            savedFingerprint = state.getString(SAVED);
            composer.setText(state.getString(DRAFT, ""));
        }
        render();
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
        lastRequest = null;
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
        state.putString(SAVED, savedFingerprint);
        state.putStringArrayList(PLAN, rows);
        state.putBoolean(DEMO, demoPlan);
        state.putString(ERROR, loading ? "请求已中断，请重试。" : error);
        state.putString(DRAFT, composer.getText().toString());
        super.onSaveInstanceState(state);
    }

    private void submit() {
        String text = composer.getText().toString().trim();
        if (text.isEmpty()) {
            composer.setError("先写一句偏好");
            return;
        }
        if (endpoint.isEmpty()) showDemo(text);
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
        savedFingerprint = null;
        rows = null;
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
        if (places.size() != 3 || originalIds == null || originalIds.size() != 3) {
            composer.setError("先在出行页选择 3 个地点");
            return;
        }
        List<OvsaClient.Poi> pois = new ArrayList<>();
        try {
            for (int i = 0; i < 3; i++) pois.add(new OvsaClient.Poi(originalIds.get(i), places.get(i)));
        } catch (IllegalArgumentException error) {
            composer.setError("所选地点缺少原始标识，请重新选择。");
            return;
        }
        begin(text);
        loading = true;
        demoPlan = false;
        showBottom();
        planIo.execute(() -> {
            ArrayList<String> formatted = null;
            String failure = null;
            try {
                OvsaClient client = endpoint.startsWith("http://")
                    ? OvsaClient.forDemo(endpoint, BuildConfig.DEBUG) : OvsaClient.forHttps(endpoint);
                formatted = planRows(client.plan(pois, text), pois);
            } catch (OvsaClient.Failure f) {
                switch (f.problem) {
                    case BUSY: failure = "行程服务正忙，稍后再试。"; break;
                    case TIMED_OUT: failure = "这次规划超时了。"; break;
                    case INVALID_REPLY: failure = "行程返回不完整，请重试。"; break;
                    case INVALID_REQUEST: failure = "地点或偏好不符合要求。"; break;
                    default: failure = "暂时连不上行程服务。"; break;
                }
            } catch (IllegalArgumentException f) {
                failure = "行程服务地址不正确。";
            }
            ArrayList<String> result = formatted;
            String message = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                rows = result;
                error = message;
                if (message != null) composer.setText(text);
                showBottom();
            });
        });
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

    private void render() {
        replies.removeAllViews();
        LinearLayout context = panel(TravelUi.PALE_BLUE);
        context.addView(TravelUi.text(this, samplePlaces ? "示例地点" : "从地图带入", 12, TravelUi.BLUE, true));
        add(context, TravelUi.text(this, String.join("  ·  ", places), 17, TravelUi.INK, true), 8);
        replies.addView(context);

        if (lastRequest == null) {
            LinearLayout intro = panel(TravelUi.WHITE);
            intro.addView(TravelUi.text(this, "今天想怎么逛？", 25, TravelUi.INK, true));
            add(intro, TravelUi.text(this, "告诉我有多少时间、想怎么走，以及中途想做什么。", 15, TravelUi.SECONDARY, false), 8);
            Button example = TravelUi.button(this, "试试半日游示例", false);
            example.setOnClickListener(v -> showDemo(SAMPLE_REQUEST));
            add(intro, example, 12);
            add(replies, intro, 13);
            return;
        }

        TextView mine = TravelUi.text(this, lastRequest, 15, TravelUi.WHITE, false);
        mine.setBackground(TravelUi.fill(TravelUi.BLUE, TravelUi.dp(this, 16)));
        mine.setPadding(TravelUi.dp(this, 14), TravelUi.dp(this, 12), TravelUi.dp(this, 14), TravelUi.dp(this, 12));
        LinearLayout.LayoutParams bubble = new LinearLayout.LayoutParams(-2, -2);
        bubble.topMargin = TravelUi.dp(this, 14);
        bubble.gravity = Gravity.END;
        mine.setMaxWidth(TravelUi.dp(this, 280));
        replies.addView(mine, bubble);

        LinearLayout plan = panel(TravelUi.WHITE);
        if (loading || error != null || rows == null) {
            plan.addView(TravelUi.text(this, loading ? "正在规划…" : (error == null ? "没有可显示的行程" : error), 16, TravelUi.INK, true));
            add(replies, plan, 13);
            return;
        }
        plan.addView(TravelUi.text(this, demoPlan ? "行程卡  /  本地示例" : "OVSA 行程建议", 12, TravelUi.BLUE, true));
        add(plan, TravelUi.text(this, demoPlan ? "半日游排版示例" : "行程安排", 21, TravelUi.INK, true), 6);
        if (demoPlan) add(plan, TravelUi.text(this, "这是一份固定示例，不是模型生成或实时导航结果。", 13, TravelUi.SECONDARY, false), 6);
        for (String line : rows) add(plan, TravelUi.text(this, line, 16, TravelUi.INK, true), 12);
        boolean alreadySaved = currentFingerprint().equals(savedFingerprint);
        Button save = TravelUi.button(this, alreadySaved ? "已保存" : "保存行程", false);
        save.setEnabled(!alreadySaved);
        save.setOnClickListener(v -> saveCurrent(save));
        add(plan, save, 12);
        add(replies, plan, 13);
    }

    private String currentFingerprint() {
        return String.join(" · ", places) + "\n" + lastRequest + "\n" + String.join("\n", rows);
    }

    private void saveCurrent(Button entry) {
        entry.setEnabled(false);
        String request = lastRequest;
        String title = String.join(" · ", places);
        String plan = String.join("\n", rows);
        boolean demo = demoPlan;
        String fingerprint = currentFingerprint();
        historyIo.execute(() -> {
            boolean done = false;
            String status = "行程已保存到「我的」。";
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                store.save(title, request, plan, demo);
                done = true;
            } catch (RuntimeException error) {
                status = "暂时无法保存行程，请重试。";
            }
            boolean saved = done;
            String message = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (saved) {
                    savedFingerprint = fingerprint;
                    entry.setText("已保存");
                    entry.setEnabled(false);
                } else entry.setEnabled(true);
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        });
    }

    @Override protected void onDestroy() { historyIo.shutdownNow(); planIo.shutdownNow(); super.onDestroy(); }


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




}
