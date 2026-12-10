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
    private static final String SAMPLE_PLACES = "sample_places";
    private static final String SAVED = "saved_fingerprint";
    private static final List<String> SAMPLE = Arrays.asList("西湖", "灵隐寺", "龙井村");
    private static final String SAMPLE_REQUEST = "我有半天，想少走路，顺路吃点东西。";

    private static final String[] SLOTS = {"09:00", "10:30", "12:00"};
    private final ExecutorService historyIo = Executors.newSingleThreadExecutor();
    private LinearLayout replies;
    private ScrollView conversation;
    private EditText composer;
    private List<String> places;
    private boolean samplePlaces;
    private String lastRequest;
    private String savedFingerprint;

    public static void chooseFrom(Activity from, List<String> names) {
        ArrayList<String> options = normalize(names, 30);
        if (options.isEmpty()) {
            new AlertDialog.Builder(from).setTitle("还没有可选地点")
                .setMessage("先搜索或收藏地点，或者看看本地示例。")
                .setNegativeButton("返回", null)
                .setPositiveButton("看示例", (d, w) -> from.startActivity(chatIntent(from, new ArrayList<>())))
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
                from.startActivity(chatIntent(from, picked));
            }).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    // Reuse the existing chat page when there is one; the explicit PLACES
    // extra (possibly empty for the sample) marks a deliberate new selection,
    // unlike a tab switch, which carries no extra and must keep the state.
    private static Intent chatIntent(Activity from, ArrayList<String> picked) {
        return new Intent(from, ItineraryActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putStringArrayListExtra(PLACES, picked);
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
        TextView mode = TravelUi.text(this, "本地示例", 12, TravelUi.BLUE, true);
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
        TextView foot = TravelUi.text(this, "当前只预览页面，不调用 OVSA 或高德路线接口", 11, TravelUi.SECONDARY, false);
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
        lastRequest = null;
        savedFingerprint = null;
        composer.setText("");
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(PLACES, new ArrayList<>(places));
        state.putBoolean(SAMPLE_PLACES, samplePlaces);
        state.putString(REQUEST, lastRequest);
        state.putString(SAVED, savedFingerprint);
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
        LinearLayout context = panel(TravelUi.PALE_BLUE);
        context.addView(TravelUi.text(this, samplePlaces ? "示例地点" : "从地图带入", 12, TravelUi.BLUE, true));
        add(context, TravelUi.text(this, String.join("  ·  ", places), 17, TravelUi.INK, true), 8);
        replies.addView(context);

        if (lastRequest == null) {
            LinearLayout intro = panel(TravelUi.WHITE);
            intro.addView(TravelUi.text(this, "今天想怎么逛？", 25, TravelUi.INK, true));
            add(intro, TravelUi.text(this, "告诉我有多少时间、想怎么走，以及中途想做什么。", 15, TravelUi.SECONDARY, false), 8);
            Button example = TravelUi.button(this, "试试半日游示例", false);
            example.setOnClickListener(v -> showRequest(SAMPLE_REQUEST));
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
        plan.addView(TravelUi.text(this, "行程卡  /  本地示例", 12, TravelUi.BLUE, true));
        add(plan, TravelUi.text(this, "半日游排版示例", 21, TravelUi.INK, true), 6);
        add(plan, TravelUi.text(this, "这是一份固定示例，不是模型生成或实时导航结果。", 13, TravelUi.SECONDARY, false), 6);

        for (int i = 0; i < places.size(); i++) {
            add(plan, TravelUi.text(this, SLOTS[i] + "   " + (i + 1) + ". " + places.get(i), 16, TravelUi.INK, true), 15);
            if (i < places.size() - 1)
                add(plan, TravelUi.text(this, "下一段 · 交通方式和用时待高德查询", 12, TravelUi.SECONDARY, false), 4);
        }
        boolean alreadySaved = currentFingerprint().equals(savedFingerprint);
        Button save = TravelUi.button(this, alreadySaved ? "已保存" : "保存行程", false);
        save.setEnabled(!alreadySaved);
        save.setOnClickListener(v -> saveCurrent(save));
        add(plan, save, 12);
        add(replies, plan, 13);
    }

    private String currentFingerprint() {
        return String.join(" · ", places) + "\n" + lastRequest;
    }

    private void saveCurrent(Button entry) {
        entry.setEnabled(false);
        String fingerprint = currentFingerprint();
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
            boolean done = false;
            String status = "行程已保存到「我的」。";
            try (AccountStore store = new AccountStore(this)) {
                if (store.getActiveAccount() == null) login = true;
                else {
                    store.saveItinerary(title, request, plan, true);
                    done = true;
                }
            } catch (AccountStore.AccountException error) {
                status = error.getMessage();
            } catch (RuntimeException error) {
                status = "暂时无法保存行程，请重试。";
            }
            boolean needsLogin = login;
            boolean saved = done;
            String message = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (saved) {
                    // Stay disabled as 已保存 until places/preferences change;
                    // render() re-enables when the fingerprint no longer matches.
                    savedFingerprint = fingerprint;
                    entry.setText("已保存");
                    entry.setEnabled(false);
                } else entry.setEnabled(true);
                if (needsLogin) {
                    new AlertDialog.Builder(this).setTitle("先登录再保存")
                        .setMessage("历史行程会保存在你的本机账号里。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("去登录", (d, w) -> startActivity(
                            new Intent(this, AccountActivity.class).addFlags(
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP)))
                        .show();
                } else Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        });
    }

    @Override protected void onDestroy() { historyIo.shutdownNow(); super.onDestroy(); }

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
