package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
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
        LinearLayout controls = new LinearLayout(this);
        controls.setClipChildren(false);
        var search = TravelUi.iconButton(this, R.drawable.ico_search, "搜索地点", 0, TravelUi.INK);
        search.setOnClickListener(v -> openPlaces(null));
        addIcon(controls, mapPanel.glassSearch(search), 0);
        addCategory(controls, R.drawable.ico_sight, "景点", "SIGHT");
        addCategory(controls, R.drawable.ico_food, "美食", "FOOD");
        addCategory(controls, R.drawable.ico_bed, "住宿", "HOTEL");

        mapPanel.setChrome(controls, TravelUi.tabs(this, TravelUi.Tab.TRAVEL));
        root.addView(mapPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private void addIcon(LinearLayout row, View control, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
        params.setMarginStart(dp(gap));
        row.addView(control, params);
    }

    private void addCategory(LinearLayout row, int icon, String label, String category) {
        var chip = TravelUi.iconButton(this, icon, label, TravelUi.PANEL, TravelUi.INK);
        chip.setOnClickListener(v -> openPlaces(category));
        addIcon(row, chip, 8);
    }

    private void openPlaces(String category) {
        Intent places = new Intent(this, PlacesActivity.class)
            .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, DeviceItineraryStore.PLACE_OWNER);
        if (category != null) places.putExtra(PlacesActivity.EXTRA_START_CATEGORY, category);
        startActivity(places);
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
