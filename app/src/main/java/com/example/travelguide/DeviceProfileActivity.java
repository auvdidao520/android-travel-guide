package com.example.travelguide;

import android.app.Activity;
import android.graphics.Bitmap;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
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
    private ImageButton accountAction;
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
        LinearLayout local = new LinearLayout(this);
        local.setBackground(TravelUi.outline(this, TravelUi.PANEL, 19));
        local.setPadding(dp(5), dp(3), dp(5), dp(3));
        add(local, R.drawable.ico_history, "历史行程", v -> startActivity(new Intent(this, ItineraryHistoryActivity.class)));
        add(local, R.drawable.ico_bookmark, "收藏地点", v -> startActivity(PlacesActivity.forSavedPlaces(this)));
        add(local, R.drawable.ico_journal, "游记", this::openNotes);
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
        accountAction = TravelUi.iconButton(this, R.drawable.ico_profile_edit, "账户资料", TravelUi.PALE_BLUE, TravelUi.BLUE);
        accountAction.setOnClickListener(v -> openAccount());
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(dp(48), dp(48));
        action.setMarginStart(dp(8));
        header.addView(accountAction, action);
        card.addView(header);
        return card;
    }

    @Override protected void onResume() {
        super.onResume();
        int generation = ++accountGeneration;
        accountName.setText("本机账户");
        accountStatus.setText("正在读取…");
        updateAccountAction(false);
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
                updateAccountAction(active == null && !unavailable);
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

    private void updateAccountAction(boolean guest) {
        accountAction.setImageResource(guest ? R.drawable.ico_sign_in : R.drawable.ico_profile_edit);
        TravelUi.describeAction(accountAction, guest ? "登录 / 注册" : "账户资料");
    }

    private void add(LinearLayout body, int icon, String name, View.OnClickListener action) {
        var button = TravelUi.iconButton(this, icon, name, 0, TravelUi.BLUE);
        button.setOnClickListener(action);
        body.addView(button, new LinearLayout.LayoutParams(0, dp(56), 1));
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
