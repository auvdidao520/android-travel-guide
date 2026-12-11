package com.example.travelguide;

import android.app.Activity;
import android.graphics.Bitmap;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.text.TextUtils;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.ScrollView;
import android.view.Gravity;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.ui.TravelLibraryPreview;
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
    private ImageButton accountAction;
    private int accountGeneration;
    private TravelLibraryPreview library;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(16), dp(12), dp(16), dp(18));
        body.addView(accountRow());
        TextView sectionLabel = TravelUi.heading(this, "旅行资料", 16);
        sectionLabel.setPadding(dp(3), dp(12), 0, dp(7));
        body.addView(sectionLabel);
        library = new TravelLibraryPreview(this, links,
            v -> startActivity(new Intent(this, ItineraryHistoryActivity.class)),
            v -> startActivity(PlacesActivity.forSavedPlaces(this)), this::openNotes);
        body.addView(library);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TravelUi.dock(this, root, TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
    }

    private LinearLayout accountRow() {
        LinearLayout header = new LinearLayout(this);
        header.setPadding(dp(3), 0, 0, 0);
        header.setGravity(Gravity.CENTER_VERTICAL);
        avatar = TravelUi.accountAvatar(this, 48);
        avatar.setOnClickListener(v -> openAccount());
        header.addView(avatar, new LinearLayout.LayoutParams(dp(48), dp(48)));
        accountName = TravelUi.text(this, "", 16, TravelUi.INK, true);
        accountName.setSingleLine(true);
        accountName.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams text = new LinearLayout.LayoutParams(0, -2, 1);
        text.setMarginStart(dp(11));
        header.addView(accountName, text);
        accountAction = TravelUi.iconButton(this, R.drawable.ico_profile_edit, "账户资料", 0, TravelUi.BLUE);
        accountAction.setOnClickListener(v -> openAccount());
        header.addView(accountAction, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return header;
    }

    @Override protected void onResume() {
        super.onResume();
        int generation = ++accountGeneration;
        accountName.setText("本机账户");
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
                updateAccountAction(active == null && !unavailable);
                TravelUi.setAccountAvatar(avatar, active == null ? null : loaded);
                if (active == null && loaded != null) loaded.recycle();
            });
        });
        library.refresh();
    }

    @Override protected void onPause() {
        ++accountGeneration;
        library.invalidatePendingRead();
        super.onPause();
    }

    private void openAccount() {
        startActivity(new Intent(this, AccountActivity.class));
    }

    private void updateAccountAction(boolean guest) {
        accountAction.setImageResource(guest ? R.drawable.ico_sign_in : R.drawable.ico_profile_edit);
        TravelUi.describeAction(accountAction, guest ? "登录 / 注册" : "账户资料");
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
