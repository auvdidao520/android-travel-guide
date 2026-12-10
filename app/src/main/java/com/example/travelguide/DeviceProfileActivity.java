package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.ScrollView;
import android.view.Gravity;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.notes.TravelNotesActivity;
import com.example.travelguide.places.SavedPlaceLinks;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class DeviceProfileActivity extends Activity {
    private static final int NOTE_SCREEN = 95;
    private final ExecutorService links = Executors.newSingleThreadExecutor();
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(20), dp(20), dp(20), dp(24));
        body.addView(TravelUi.heading(this, "我的", 28));
        LinearLayout local = TravelUi.column(this);
        local.setBackground(TravelUi.outline(this, TravelUi.WHITE, 17));
        local.setPadding(dp(10), dp(10), dp(10), dp(10));
        var localLabel = TravelUi.text(this, "旅行记录", 13, TravelUi.SECONDARY, true);
        localLabel.setPadding(dp(9), dp(4), 0, dp(6));
        local.addView(localLabel);
        add(local, "历史行程", ItineraryHistoryActivity.class);
        TravelUi.separator(this, local);
        add(local, "游记", TravelNotesActivity.class);
        LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(-1, -2);
        card.topMargin = dp(18);
        body.addView(local, card);
        var localNotice = TravelUi.text(this, "行程和游记保存在此设备，无需登录。", 14, TravelUi.SECONDARY, false);
        localNotice.setPadding(dp(4), dp(10), dp(4), dp(13));
        body.addView(localNotice);
        add(body, "旧版账号资料", AccountActivity.class);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TravelUi.dock(this, root, TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
    }

    private void add(LinearLayout body, String name, Class<? extends Activity> screen) {
        Button button = new Button(this);
        button.setText(name);
        TravelUi.soften(this, button, TravelUi.WHITE, TravelUi.INK, 10);
        button.setTextSize(16);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setOnClickListener(v -> {
            if (screen != TravelNotesActivity.class) {
                startActivity(new Intent(this, screen));
                return;
            }
            button.setEnabled(false);
            links.execute(() -> {
                Intent notes = new Intent(this, TravelNotesActivity.class);
                try { TravelNotesActivity.withSavedPins(notes, SavedPlaceLinks.forNotebook(this)); }
                catch (Exception ignored) { /* Notebook still opens without pins. */ }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    button.setEnabled(true);
                    startActivityForResult(notes, NOTE_SCREEN);
                });
            });
        });
        body.addView(button, new LinearLayout.LayoutParams(-1, -2));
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
