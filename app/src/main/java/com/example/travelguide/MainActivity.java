package com.example.travelguide;

import android.animation.LayoutTransition;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.ui.TravelUi;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final ExecutorService accountLookup = Executors.newSingleThreadExecutor();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = TravelUi.column(this);
        content.setPadding(dp(22), dp(18), dp(22), dp(22));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(TravelUi.tabs(this, TravelUi.Tab.TRAVEL));
        setContentView(root);

        content.addView(TravelUi.text(this, "旅行指南", 13, TravelUi.SECONDARY, true));
        put(content, TravelUi.text(this, "出行", 37, TravelUi.INK, true), 6);
        put(content, TravelUi.text(this, "找一个想去的地方。", 16, TravelUi.SECONDARY, false), 3);

        LinearLayout explore = TravelUi.column(this);
        explore.setBackground(TravelUi.fill(TravelUi.WHITE, dp(24)));
        explore.setPadding(dp(17), dp(19), dp(17), dp(17));
        explore.setLayoutTransition(new LayoutTransition());
        put(content, explore, 24);
        explore.addView(TravelUi.text(this, "地图与地点", 23, TravelUi.INK, true));
        put(explore, TravelUi.text(this, "搜索景点、美食和住宿，找到以后可以保存到地图。", 15,
            TravelUi.SECONDARY, false), 7);
        Button search = button("打开地点搜索", TravelUi.BLUE, TravelUi.WHITE, v -> openPlaces(v, null));
        put(explore, search, 19);

        LinearLayout shortcuts = TravelUi.column(this);
        shortcuts.setVisibility(View.GONE);
        Button categories = button("展开地点分类", TravelUi.PALE_BLUE, TravelUi.BLUE, v -> {
            boolean show = shortcuts.getVisibility() != View.VISIBLE;
            shortcuts.setVisibility(show ? View.VISIBLE : View.GONE);
            ((Button) v).setText(show ? "收起地点分类" : "展开地点分类");
        });
        put(explore, categories, 9);
        put(explore, shortcuts, 10);
        put(shortcuts, button("景点", TravelUi.BACKGROUND, TravelUi.INK, v -> openPlaces(v, "SIGHT")), 0);
        put(shortcuts, button("美食", TravelUi.BACKGROUND, TravelUi.INK, v -> openPlaces(v, "FOOD")), 6);
        put(shortcuts, button("住宿", TravelUi.BACKGROUND, TravelUi.INK, v -> openPlaces(v, "HOTEL")), 6);
    }

    private void openPlaces(View entry, String category) {
        entry.setEnabled(false);
        accountLookup.execute(() -> {
            try (AccountStore accounts = new AccountStore(this)) {
                AccountStore.Account active = accounts.getActiveAccount();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    entry.setEnabled(true);
                    if (active == null) {
                        Toast.makeText(this, R.string.places_require_account, Toast.LENGTH_SHORT).show();
                        startActivity(new Intent(this, AccountActivity.class).addFlags(
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                        return;
                    }
                    Intent places = new Intent(this, PlacesActivity.class)
                        .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, Long.toString(active.id));
                    if (category != null) places.putExtra(PlacesActivity.EXTRA_START_CATEGORY, category);
                    startActivity(places);
                });
            } catch (RuntimeException error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    entry.setEnabled(true);
                    Toast.makeText(this, R.string.places_account_error, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private Button button(String label, int color, int fg, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        TravelUi.soften(this, button, color, fg, 15);
        button.setOnClickListener(action);
        return button;
    }

    private void put(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.topMargin = dp(gap);
        parent.addView(child, margin);
    }

    @Override protected void onDestroy() {
        accountLookup.shutdownNow();
        super.onDestroy();
    }

    private int dp(int n) { return TravelUi.dp(this, n); }
}
