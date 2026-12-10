package com.example.travelguide;

import android.animation.LayoutTransition;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.places.TravelMapPanel;
import com.example.travelguide.ui.TravelUi;


public final class MainActivity extends Activity {
    private TravelMapPanel mapPanel;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout controls = TravelUi.column(this);
        controls.setPadding(dp(18), dp(6), dp(18), dp(9));
        controls.addView(TravelUi.text(this, "出行", 32, TravelUi.INK, true));
        put(controls, button("搜索地点", TravelUi.WHITE, TravelUi.BLUE, v -> openPlaces(null)), 7);
        root.addView(controls);

        mapPanel = new TravelMapPanel(this, savedInstanceState);
        root.addView(mapPanel, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout tools = TravelUi.column(this);
        tools.setBackgroundColor(TravelUi.WHITE);
        tools.setPadding(dp(12), dp(5), dp(12), dp(5));
        tools.setLayoutTransition(new LayoutTransition());
        LinearLayout categories = new LinearLayout(this);
        categories.setVisibility(View.GONE);
        Button toggle = button("展开地点分类", TravelUi.WHITE, TravelUi.BLUE, v -> {
            boolean show = categories.getVisibility() != View.VISIBLE;
            categories.setVisibility(show ? View.VISIBLE : View.GONE);
            ((Button) v).setText(show ? "收起地点分类" : "展开地点分类");
        });
        put(tools, toggle, 0);
        addCategory(categories, "景点", "SIGHT");
        addCategory(categories, "美食", "FOOD");
        addCategory(categories, "住宿", "HOTEL");
        put(tools, categories, 3);
        root.addView(tools);
        root.addView(TravelUi.tabs(this, TravelUi.Tab.TRAVEL));
        setContentView(root);
    }

    private void addCategory(LinearLayout row, String label, String category) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(dp(3), 0, dp(3), 0);
        row.addView(button(label, TravelUi.PALE_BLUE, TravelUi.BLUE, v -> openPlaces(category)), p);
    }

    private void openPlaces(String category) {
        Intent places = new Intent(this, PlacesActivity.class)
            .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, DeviceItineraryStore.PLACE_OWNER);
        if (category != null) places.putExtra(PlacesActivity.EXTRA_START_CATEGORY, category);
        startActivity(places);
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

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (mapPanel == null || !mapPanel.handleActivityResult(code, result, data)) {
            super.onActivityResult(code, result, data);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (mapPanel != null) mapPanel.resumeMap();
    }

    @Override protected void onPause() {
        if (mapPanel != null) mapPanel.pauseMap();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (mapPanel != null) mapPanel.saveMap(state);
        super.onSaveInstanceState(state);
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        if (mapPanel != null) mapPanel.lowMemoryMap();
    }

    @Override protected void onDestroy() {
        if (mapPanel != null) mapPanel.destroyMap();
        super.onDestroy();
    }

    private int dp(int n) { return TravelUi.dp(this, n); }
}
