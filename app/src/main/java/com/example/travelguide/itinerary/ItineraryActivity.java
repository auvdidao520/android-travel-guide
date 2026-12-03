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

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.ui.TravelUi;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

public final class ItineraryActivity extends Activity {
    private static final String PLACES = "itinerary_places";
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
    private LinearLayout replies;
    private ScrollView conversation;
    private EditText composer;
    private List<String> places;
    private boolean samplePlaces;
    private String lastRequest;

    public static void chooseFrom(Activity from, List<String> names) {
        ArrayList<String> options = normalize(names, 30);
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
                ArrayList<String> picked = new ArrayList<>();
                for (int index : chosen) picked.add(options.get(index));
                from.startActivity(new Intent(from, ItineraryActivity.class)
                    .putStringArrayListExtra(PLACES, picked));
            }).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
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
        ArrayList<String> selected = normalize(getIntent().getStringArrayListExtra(PLACES), 3);
        samplePlaces = selected.isEmpty();
        places = samplePlaces ? SAMPLE : selected;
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
        TextView mode = label("本地示例", 12, ACCENT, true);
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
        TextView foot = label("当前只预览页面，不调用 OVSA 或高德路线接口", 11, MUTED, false);
        foot.setGravity(Gravity.CENTER);
        add(bottom, foot, 7);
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
            composer.setText(state.getString(DRAFT, ""));
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString(REQUEST, lastRequest);
        state.putString(DRAFT, composer.getText().toString());
        super.onSaveInstanceState(state);
    }

    private void submit() {
        String text = composer.getText().toString().trim();
        if (text.isEmpty()) {
            composer.setError("先写一句偏好");
            return;
        }
        showRequest(text);
    }

    private void showRequest(String text) {
        lastRequest = text;
        composer.setText("");
        composer.clearFocus();
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(composer.getWindowToken(), 0);
        render();
        conversation.post(() -> conversation.fullScroll(View.FOCUS_DOWN));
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
            add(intro, label("告诉我有多少时间、想怎么走，以及中途想做什么。", 15, MUTED, false), 8);
            Button example = button("试试半日游示例", false);
            example.setOnClickListener(v -> showRequest(SAMPLE_REQUEST));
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
        plan.addView(label("行程卡  /  本地示例", 12, ACCENT, true));
        add(plan, label("半日游排版示例", 21, INK, true), 6);
        add(plan, label("这是一份固定示例，不是模型生成或实时导航结果。", 13, MUTED, false), 6);

        for (int i = 0; i < places.size(); i++) {
            add(plan, label(SLOTS[i] + "   " + (i + 1) + ". " + places.get(i), 16, INK, true), 15);
            if (i < places.size() - 1)
                add(plan, label("下一段 · 交通方式和用时待高德查询", 12, MUTED, false), 4);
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
        StringBuilder snapshot = new StringBuilder();
        for (int i = 0; i < places.size(); i++) {
            if (i > 0) snapshot.append('\n');
            snapshot.append(SLOTS[i]).append("   ").append(places.get(i));
        }
        String plan = snapshot.toString();
        historyIo.execute(() -> {
            boolean login = false;
            String status = "行程已保存到「我的」。";
            try (AccountStore store = new AccountStore(this)) {
                if (store.getActiveAccount() == null) login = true;
                else store.saveItinerary(title, request, plan, true);
            } catch (AccountStore.AccountException error) {
                status = error.getMessage();
            } catch (RuntimeException error) {
                status = "暂时无法保存行程，请重试。";
            }
            boolean needsLogin = login;
            String message = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                entry.setEnabled(true);
                if (needsLogin) {
                    new AlertDialog.Builder(this).setTitle("先登录再保存")
                        .setMessage("历史行程会保存在你的本机账号里。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("去登录", (d, w) -> startActivity(new Intent(this, AccountActivity.class)))
                        .show();
                } else Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        });
    }

    @Override protected void onDestroy() { historyIo.shutdownNow(); super.onDestroy(); }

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
