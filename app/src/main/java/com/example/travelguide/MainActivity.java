package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.itinerary.TripMapPreview;
import com.example.travelguide.places.TravelMapPanel;
import com.example.travelguide.ui.TravelUi;


/** Full-screen map home: floating glass search pill, category chips and dock over the map. */
public final class MainActivity extends Activity {
    private TravelMapPanel mapPanel;
    private TravelUi.TabDock tabs;
    // While this page is resumed, a finishing draft is delivered straight to
    // the map instead of waiting for a later onResume that may never come.
    private final TripMapPreview.Listener tripListener = trip -> {
        if (mapPanel != null) mapPanel.showTrip(trip);
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);

        mapPanel = new TravelMapPanel(this, savedInstanceState);

        LinearLayout controls = TravelUi.column(this);
        Button search = button("搜索地点", TravelUi.SECONDARY, v -> openPlaces(null));
        search.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        search.setTextSize(15);
        search.setPadding(dp(18), 0, dp(18), 0);
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ico_search, 0, 0, 0);
        search.setCompoundDrawablePadding(dp(10));
        controls.addView(mapPanel.glassOverMap(search, 26),
            new LinearLayout.LayoutParams(-1, dp(52)));

        LinearLayout categories = new LinearLayout(this);
        addCategory(categories, "景点", "SIGHT", R.drawable.ico_sight);
        addCategory(categories, "美食", "FOOD", R.drawable.ico_food);
        addCategory(categories, "住宿", "HOTEL", R.drawable.ico_hotel);
        LinearLayout.LayoutParams chips = new LinearLayout.LayoutParams(-2, -2);
        chips.topMargin = dp(10);
        controls.addView(categories, chips);

        tabs = TravelUi.tabs(this, TravelUi.Tab.TRAVEL);
        mapPanel.setChrome(controls, tabs);
        root.addView(mapPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        // Map page: stagger only the floating chrome (search pill, chips);
        // the map surface itself never translates.
        TravelUi.enterStagger(controls);
    }

    private void addCategory(LinearLayout row, String label, String category, int icon) {
        // Leading icon plus the label (#62): the icon alone would be
        // ambiguous, the label alone crowded the map chrome.
        Button chip = button(label, TravelUi.INK, v -> openPlaces(category));
        chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        chip.setTextSize(14);
        chip.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
        chip.setCompoundDrawableTintList(ColorStateList.valueOf(TravelUi.BLUE));
        chip.setCompoundDrawablePadding(dp(6));
        chip.setMinHeight(dp(48));
        chip.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
        p.rightMargin = dp(8);
        row.addView(mapPanel.glassOverMap(chip, 20), p);
    }

    private void openPlaces(String category) {
        // The new destination wins immediately, even before onPause (#831).
        tabs.cancelPendingNavigation();
        Intent places = new Intent(this, PlacesActivity.class)
            .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, DeviceItineraryStore.PLACE_OWNER);
        if (category != null) places.putExtra(PlacesActivity.EXTRA_START_CATEGORY, category);
        startActivity(places);
    }

    /** Transparent pill; the glass lens (or its gradient fallback) provides the material. */
    private Button button(String label, int fg, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        TravelUi.soften(this, button, 0x00ffffff, fg, 26);
        button.setOnClickListener(action);
        return button;
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (mapPanel == null || !mapPanel.handleActivityResult(code, result, data)) {
            super.onActivityResult(code, result, data);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (mapPanel != null) mapPanel.onLocationPermissionResult(code, results);
    }

    @Override protected void onResume() {
        super.onResume();
        if (mapPanel != null) {
            TripMapPreview.listen(tripListener);
            var trip = TripMapPreview.take();
            if (trip != null) mapPanel.showTrip(trip);
            mapPanel.resumeMap();
        }
    }

    @Override protected void onPause() {
        tabs.cancelPendingNavigation();
        TripMapPreview.unlisten(tripListener);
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
