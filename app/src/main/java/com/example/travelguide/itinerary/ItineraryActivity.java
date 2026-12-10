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
    private static final String DRAFT = "draft_preferences";
    private static final List<String> SAMPLE = Arrays.asList("西湖", "灵隐寺", "龙井村");
    private static final String SAMPLE_REQUEST = "我有半天，想少走路，顺路吃点东西。";
    private static final int SURFACE = TravelUi.BACKGROUND;
    private static final int INK = TravelUi.INK;
    private static final int MUTED = TravelUi.SECONDARY;
    private static final int ACCENT = TravelUi.BLUE;
    private static final int TINT = TravelUi.PALE_BLUE;
    private static final int WHITE = TravelUi.WHITE;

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
    private Button send;
    private List<String> places;
    private boolean samplePlaces;
    private String lastRequest;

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
                .setPositiveButton("看示例", (d, w) -> from.startActivity(new Intent(from, ItineraryActivity.class)))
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
                from.startActivity(new Intent(from, ItineraryActivity.class)
                    .putStringArrayListExtra(PLACES, picked).putStringArrayListExtra(IDS, pickedIds));
            }).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ArrayList<String> selected = getIntent().getStringArrayListExtra(PLACES);
        samplePlaces = selected == null || selected.isEmpty() || selected.size() > 3;
        places = samplePlaces ? SAMPLE : selected;
        originalIds = getIntent().getStringArrayListExtra(IDS);
        LinearLayout page = column();
        LinearLayout bar = column();
        bar.setBackgroundColor(WHITE);
        bar.setPadding(dp(18), dp(9), dp(18), dp(9));
        bar.addView(TravelUi.heading(this, "AI 行程", 27));
        bar.addView(label(endpoint.isEmpty() ? "本地示例 · 未连行程服务" : "使用行程服务", 13, MUTED, false));
        page.addView(bar);
        TravelUi.separator(this, page);

        conversation = new ScrollView(this);
        conversation.setFillViewport(true);
        conversation.setClipToPadding(false);
        replies = column();
        replies.setPadding(dp(18), dp(12), dp(18), dp(16));
        conversation.addView(replies);
        page.addView(conversation, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = column();
        bottom.setBackgroundColor(WHITE);
        bottom.setPadding(dp(16), dp(8), dp(16), dp(12));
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
        composer.setBackground(TravelUi.outline(this, SURFACE, 15));
        composer.setMinimumHeight(dp(48));
        controls.addView(composer, new LinearLayout.LayoutParams(0, -2, 1));
        send = button("发送", true);
        LinearLayout.LayoutParams sendSpace = new LinearLayout.LayoutParams(-2, -2);
        sendSpace.leftMargin = dp(8);
        controls.addView(send, sendSpace);
        bottom.addView(controls);
        TravelUi.separator(this, page);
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
            error = state.getString(ERROR);
            composer.setText(state.getString(DRAFT, ""));
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString(REQUEST, lastRequest);
        state.putStringArrayList(PLAN, rows);
        state.putBoolean(DEMO, demoPlan);
        state.putString(ERROR, loading ? "请求已中断，请重试。" : error);
        state.putString(DRAFT, loading ? lastRequest : composer.getText().toString());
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
        send.setEnabled(!loading);
        replies.removeAllViews();
        LinearLayout context = panel(TINT);
        context.addView(label(samplePlaces ? "示例地点" : "从地图带入", 12, ACCENT, true));
        add(context, label(String.join("  ·  ", places), 16, INK, true), 4);
        replies.addView(context);

        if (lastRequest == null) {
            add(replies, TravelUi.heading(this, "今天想怎么逛？", 25), 23);
            String guidance = endpoint.isEmpty()
                ? "可以先试试离线示例。示例不会调用 AI。"
                : samplePlaces ? "从出行页选好三个地点，就能按你的偏好排行程。"
                    : "告诉我出发时间、想逛多久，或希望少走些路。";
            add(replies, label(guidance, 15, MUTED, false), 6);
            Button example = button("试试半日游示例", false);
            example.setOnClickListener(v -> showDemo(SAMPLE_REQUEST));
            add(replies, example, 13);
            return;
        }

        TextView mine = label(lastRequest, 15, WHITE, false);
        mine.setBackground(round(ACCENT, 16));
        mine.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams bubble = new LinearLayout.LayoutParams(-2, -2);
        bubble.topMargin = dp(14);
        bubble.gravity = Gravity.END;
        mine.setMaxWidth(dp(280));
        replies.addView(mine, bubble);

        LinearLayout plan = panel(WHITE);
        if (loading || error != null || rows == null) {
            TextView status = label(loading ? "正在规划…" : (error == null ? "没有可显示的行程" : error),
                16, error == null ? INK : TravelUi.WARNING, true);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            plan.addView(status);
            if (error != null && composer.length() > 0) {
                add(plan, label("你的偏好还在输入框里。", 14, MUTED, false), 5);
            }
            add(replies, plan, 13);
            return;
        }
        plan.addView(label(demoPlan ? "行程卡  /  本地示例" : "OVSA 行程建议", 12, ACCENT, true));
        add(plan, label(demoPlan ? "半日游" : "行程安排", 21, INK, true), 6);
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
        Button save = button("保存行程", false);
        save.setOnClickListener(v -> saveCurrent(save));
        add(plan, save, 12);
        add(replies, plan, 13);
    }

    private void saveCurrent(Button entry) {
        entry.setEnabled(false);
        String request = lastRequest;
        String title = String.join(" · ", places);
        String plan = String.join("\n", rows);
        boolean demo = demoPlan;
        historyIo.execute(() -> {
            String status = "行程已保存到「我的」。";
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                store.save(title, request, plan, demo);
            } catch (RuntimeException error) {
                status = "暂时无法保存行程，请重试。";
            }
            String message = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                entry.setEnabled(true);
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        });
    }

    @Override protected void onDestroy() { historyIo.shutdownNow(); planIo.shutdownNow(); super.onDestroy(); }

    private LinearLayout column() {
        return TravelUi.column(this);
    }

    private LinearLayout panel(int color) {
        LinearLayout view = column();
        view.setBackground(round(color, 18));
        view.setPadding(dp(16), dp(15), dp(16), dp(15));
        return view;
    }

    private void add(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        parent.addView(child, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        return TravelUi.text(this, text, size, color, bold);
    }

    private Button button(String text, boolean filled) {
        Button button = new Button(this);
        button.setText(text);
        TravelUi.soften(this, button, filled ? ACCENT : TINT, filled ? WHITE : ACCENT, 16);
        return button;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int value) {
        return TravelUi.dp(this, value);
    }
}
