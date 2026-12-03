package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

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
        body.setPadding(dp(22), dp(18), dp(22), dp(18));
        body.addView(TravelUi.text(this, "我的", 32, TravelUi.INK, true));
        add(body, "历史行程", ItineraryHistoryActivity.class, 10);
        add(body, "游记", TravelNotesActivity.class, 7);
        add(body, "旧版账号资料", AccountActivity.class, 7);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
    }

    private void add(LinearLayout body, String name, Class<? extends Activity> screen, int gap) {
        Button button = new Button(this);
        button.setText(name);
        TravelUi.soften(this, button, TravelUi.WHITE, TravelUi.BLUE, 16);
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
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(gap);
        body.addView(button, p);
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
