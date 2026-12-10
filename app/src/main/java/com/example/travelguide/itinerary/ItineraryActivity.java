package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.widget.Toast;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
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
    private static final String SELECTED_ROUTE = "itinerary_selected_route";
    private static final String PLANNED_ROUTE = "itinerary_planned_route";
    private static final String PLAN = "displayed_plan";
    private static final String DEMO = "is_demo_plan";
    private static final String ERROR = "request_error";
    private static final String REQUEST = "requested_preferences";
    private static final String DRAFT = "draft_preferences";
    private static final List<String> SAMPLE = Arrays.asList("西湖", "灵隐寺", "龙井村");
    private static final String SAMPLE_REQUEST = "我有半天，想少走路，顺路吃点东西。";
    private static final int SURFACE = 0xfff6f7fb;
    private static final int INK = 0xff191f30;
    private static final int MUTED = 0xff505a70;
    private static final int ACCENT = TravelUi.BLUE;
    private static final int TINT = TravelUi.PALE_BLUE;
    private static final int WHITE = 0xffffffff;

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
    private ItineraryRoute selectedRoute, plannedRoute;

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
                Intent itinerary = new Intent(from, ItineraryActivity.class)
                    .putStringArrayListExtra(PLACES, picked).putStringArrayListExtra(IDS, pickedIds);
                ItineraryRoute coordinates = ItineraryRoute.ordered(coordinateCandidates, pickedIds);
                if (coordinates != null) itinerary.putExtra(SELECTED_ROUTE, coordinates.toJson());
                from.startActivity(itinerary);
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
        selectedRoute = ItineraryRoute.parse(getIntent().getStringExtra(SELECTED_ROUTE));
        LinearLayout page = column();
        page.setBackgroundColor(SURFACE);
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
                return insets;
            });
        } else {
            page.setFitsSystemWindows(true);
        }
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(6), dp(16), dp(6));
        Button back = button("‹", false);
        back.setContentDescription("返回");
        back.setMinWidth(dp(48));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = label("AI 行程", 21, INK, true);
        title.setPadding(dp(12), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView mode = label(endpoint.isEmpty() ? "本地示例" : "OVSA", 12, ACCENT, true);
        mode.setBackground(round(TINT, 15));
        mode.setPadding(dp(12), dp(7), dp(12), dp(7));
        bar.addView(mode);
        page.addView(bar);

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
        composer.setSingleLine(true);
        composer.setImeOptions(EditorInfo.IME_ACTION_SEND);
        composer.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        composer.setPadding(dp(14), dp(10), dp(14), dp(10));
        composer.setBackground(round(SURFACE, 16));
        controls.addView(composer, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button send = button("发送", true);
        LinearLayout.LayoutParams sendSpace = new LinearLayout.LayoutParams(dp(70), dp(50));
        sendSpace.leftMargin = dp(8);
        controls.addView(send, sendSpace);
        bottom.addView(controls);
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
            if (!demoPlan) plannedRoute = ItineraryRoute.parse(state.getString(PLANNED_ROUTE));
            error = state.getString(ERROR);
            composer.setText(state.getString(DRAFT, ""));
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString(REQUEST, lastRequest);
        state.putStringArrayList(PLAN, rows);
        state.putBoolean(DEMO, demoPlan);
        if (plannedRoute != null) state.putString(PLANNED_ROUTE, plannedRoute.toJson());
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
            ItineraryRoute route = null;
            String failure = null;
            try {
                OvsaClient client = endpoint.startsWith("http://")
                    ? OvsaClient.forDemo(endpoint, BuildConfig.DEBUG) : OvsaClient.forHttps(endpoint);
                OvsaClient.Plan plan = client.plan(pois, text);
                formatted = planRows(plan, pois);
                if (selectedRoute != null) {
                    List<String> ordered = new ArrayList<>();
                    for (OvsaClient.Stop stop : plan.stops) ordered.add(stop.placeId);
                    route = ItineraryRoute.ordered(selectedRoute.stops(), ordered);
                }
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
            ItineraryRoute routeResult = route;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                rows = result;
                plannedRoute = routeResult;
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
        LinearLayout context = panel(TINT);
        context.addView(label(samplePlaces ? "示例地点" : "从地图带入", 12, ACCENT, true));
        add(context, label(String.join("  ·  ", places), 17, INK, true), 8);
        replies.addView(context);

        if (lastRequest == null) {
            LinearLayout intro = panel(WHITE);
            intro.addView(label("今天想怎么逛？", 25, INK, true));
            Button example = button("试试半日游示例", false);
            example.setOnClickListener(v -> showDemo(SAMPLE_REQUEST));
            add(intro, example, 12);
            add(replies, intro, 13);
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
            plan.addView(label(loading ? "正在规划…" : (error == null ? "没有可显示的行程" : error), 16, INK, true));
            add(replies, plan, 13);
            return;
        }
        plan.addView(label(demoPlan ? "行程卡  /  本地示例" : "OVSA 行程建议", 12, ACCENT, true));
        add(plan, label(demoPlan ? "半日游" : "行程安排", 21, INK, true), 6);
        for (String line : rows) add(plan, label(line, 16, INK, true), 12);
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
        ItineraryRoute route = plannedRoute;
        historyIo.execute(() -> {
            String status = "行程已保存到「我的」。";
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                store.save(title, request, plan, demo, route);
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
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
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
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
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
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
