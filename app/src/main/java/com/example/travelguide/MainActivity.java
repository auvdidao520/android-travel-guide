package com.example.travelguide;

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
        controls.setBackground(TravelUi.glass(this, 23));
        controls.setElevation(dp(5));
        controls.setPadding(dp(12), dp(8), dp(12), dp(4));
        TextView title = TravelUi.heading(this, "出行", 22);
        title.setPadding(dp(4), 0, 0, 0);
        controls.addView(title);
        Button search = button("搜索地点", 0x80ffffff, TravelUi.BLUE, v -> openPlaces(null));
        search.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        put(controls, search, 3);
        LinearLayout categories = new LinearLayout(this);
        addCategory(categories, "景点", "SIGHT");
        addCategory(categories, "美食", "FOOD");
        addCategory(categories, "住宿", "HOTEL");
        put(controls, categories, 1);

        mapPanel = new TravelMapPanel(this, savedInstanceState);
        mapPanel.setChrome(controls, TravelUi.tabs(this, TravelUi.Tab.TRAVEL));
        root.addView(mapPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private void addCategory(LinearLayout row, String label, String category) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(dp(3), 0, dp(3), 0);
        row.addView(button(label, 0x00ffffff, TravelUi.INK, v -> openPlaces(category)), p);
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
