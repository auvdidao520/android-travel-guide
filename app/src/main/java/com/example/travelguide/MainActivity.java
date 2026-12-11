package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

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
        mapPanel = new TravelMapPanel(this, savedInstanceState);
        LinearLayout controls = TravelUi.column(this);
        controls.setClipChildren(false);
        Button search = button("搜索地点", 0x00ffffff, TravelUi.INK, v -> openPlaces(null));
        search.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ico_search, 0, 0, 0);
        search.setCompoundDrawablePadding(dp(10));
        search.setTextSize(15);

        LinearLayout categories = new LinearLayout(this);
        categories.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        addCategory(categories, "景点", "SIGHT");
        addCategory(categories, "美食", "FOOD");
        addCategory(categories, "住宿", "HOTEL");
        controls.addView(mapPanel.glassSearch(search), new LinearLayout.LayoutParams(-1, dp(48)));
        put(controls, categories, 6);

        mapPanel.setChrome(controls, TravelUi.tabs(this, TravelUi.Tab.TRAVEL));
        root.addView(mapPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private void addCategory(LinearLayout row, String label, String category) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMarginEnd(dp(6));
        Button chip = button(label, TravelUi.PANEL, TravelUi.INK, v -> openPlaces(category));
        chip.setTextSize(13);
        chip.setMinimumWidth(dp(64));
        row.addView(chip, p);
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
