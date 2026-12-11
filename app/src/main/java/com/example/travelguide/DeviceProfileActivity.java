package com.example.travelguide;

import android.app.Activity;
import android.graphics.Bitmap;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.ScrollView;
import android.view.Gravity;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.notes.TravelNotesActivity;
import com.example.travelguide.places.SavedPlaceLinks;
import com.example.travelguide.places.PlacesActivity;

import java.io.IOException;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class DeviceProfileActivity extends Activity {
    private static final int NOTE_SCREEN = 95;
    private final ExecutorService links = Executors.newSingleThreadExecutor();
    private ImageView avatar;
    private TextView accountName;
    private TextView accountStatus;
    private Button accountAction;
    private int accountGeneration;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(18), dp(15), dp(18), dp(24));
        body.addView(TravelUi.heading(this, "我的", 26));
        section(body, accountCard(), 14);
        TextView sectionLabel = TravelUi.text(this, "旅行资料", 13, TravelUi.SECONDARY, true);
        sectionLabel.setPadding(dp(4), 0, 0, dp(7));
        section(body, sectionLabel, 20);
        LinearLayout local = TravelUi.column(this);
        local.setBackground(TravelUi.outline(this, TravelUi.PANEL, 19));
        local.setPadding(dp(5), dp(3), dp(5), dp(3));
        add(local, "历史行程", v -> startActivity(new Intent(this, ItineraryHistoryActivity.class)));
        TravelUi.separator(this, local);
        add(local, "收藏地点", v -> startActivity(PlacesActivity.forSavedPlaces(this)));
        TravelUi.separator(this, local);
        add(local, "游记", this::openNotes);
        body.addView(local);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TravelUi.dock(this, root, TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
    }

    private void section(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
        row.topMargin = dp(gap);
        parent.addView(child, row);
    }

    private LinearLayout accountCard() {
        LinearLayout card = TravelUi.column(this);
        card.setBackground(TravelUi.outline(this, TravelUi.PANEL, 22));
        card.setPadding(dp(15), dp(15), dp(15), dp(12));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        avatar = TravelUi.accountAvatar(this, 60);
        avatar.setOnClickListener(v -> openAccount());
        header.addView(avatar, new LinearLayout.LayoutParams(dp(60), dp(60)));
        LinearLayout detail = TravelUi.column(this);
        accountName = TravelUi.text(this, "", 21, TravelUi.INK, true);
        detail.addView(accountName);
        accountStatus = TravelUi.text(this, "", 13, TravelUi.SECONDARY, false);
        detail.addView(accountStatus);
        LinearLayout.LayoutParams text = new LinearLayout.LayoutParams(0, -2, 1);
        text.setMarginStart(dp(13));
        header.addView(detail, text);
        card.addView(header);
        accountAction = TravelUi.button(this, "账户资料", false);
        accountAction.setOnClickListener(v -> openAccount());
        section(card, accountAction, 12);
        return card;
    }

    @Override protected void onResume() {
        super.onResume();
        int generation = ++accountGeneration;
        accountName.setText("本机账户");
        accountStatus.setText("正在读取…");
        accountAction.setText("账户资料");
        TravelUi.setAccountAvatar(avatar, null);
        links.execute(() -> {
            AccountStore.Account account = null;
            Bitmap photo = null;
            boolean failed = false;
            try (AccountStore store = new AccountStore(getApplicationContext())) {
                account = store.getActiveAccount();
                if (account != null) photo = store.loadAvatar(account.id);
            } catch (IOException | AccountStore.AccountException | RuntimeException unavailable) {
                failed = true;
            }
            AccountStore.Account active = failed ? null : account;
            Bitmap loaded = photo;
            boolean unavailable = failed;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || generation != accountGeneration) {
                    if (loaded != null) loaded.recycle();
                    return;
                }
                accountName.setText(active != null ? active.nickname : unavailable ? "账户暂不可用" : "未登录");
                accountStatus.setText(active != null ? "本机账号 · " + active.username
                    : unavailable ? "可打开账户页重试" : "无需登录也可使用旅行功能");
                accountAction.setText(active != null || unavailable ? "账户资料" : "登录 / 注册");
                TravelUi.setAccountAvatar(avatar, active == null ? null : loaded);
                if (active == null && loaded != null) loaded.recycle();
            });
        });
    }

    @Override protected void onPause() {
        ++accountGeneration;
        super.onPause();
    }

    private void openAccount() {
        startActivity(new Intent(this, AccountActivity.class));
    }

    private void add(LinearLayout body, String name, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(name);
        TravelUi.soften(this, button, TravelUi.PANEL, TravelUi.INK, 12);
        button.setTextSize(16);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setOnClickListener(action);
        body.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }

    private void openNotes(View entry) {
        entry.setEnabled(false);
        links.execute(() -> {
            Intent notes = new Intent(this, TravelNotesActivity.class);
            try { TravelNotesActivity.withSavedPins(notes, SavedPlaceLinks.forNotebook(this)); }
            catch (Exception ignored) { /* Notebook still opens without pins. */ }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                entry.setEnabled(true);
                startActivityForResult(notes, NOTE_SCREEN);
            });
        });
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != NOTE_SCREEN || result != RESULT_OK || data == null
                || !TravelNotesActivity.ACTION_VIEW_PIN.equals(
                    data.getStringExtra(TravelNotesActivity.EXTRA_RESULT_ACTION))) return;
        String id = data.getStringExtra(TravelNotesActivity.EXTRA_PIN_ID);
        links.execute(() -> {
            Intent map = null;
            try { map = SavedPlaceLinks.openMap(this, id); }
            catch (Exception ignored) { /* An invalid or removed pin is not opened. */ }
            Intent target = map;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (target != null) startActivity(target);
                else Toast.makeText(this, "这个地点已不在本机收藏中。", Toast.LENGTH_SHORT).show();
            });
        });
    }
    @Override protected void onDestroy() { links.shutdownNow(); super.onDestroy(); }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
