package com.example.travelguide.places;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.FrameLayout;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.MapView;
import com.amap.api.maps.MapsInitializer;
import com.amap.api.maps.model.LatLng;
import com.amap.api.maps.model.LatLngBounds;
import com.amap.api.maps.model.MarkerOptions;
import java.util.ArrayList;

import com.example.travelguide.itinerary.ItineraryActivity;
import com.example.travelguide.itinerary.ItineraryRoute;

public final class PlacesMapActivity extends Activity {
    static final String REAL_COORDINATES = "real_itinerary_coordinates";
    private MapView mapView;
    private LinearLayout page;
    private TextView status;
    private FrameLayout mapSurface;
    private boolean resumed;
    private ArrayList<String> names, labels, ids;
    private double[] coords;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        names = getIntent().getStringArrayListExtra("names");
        labels = getIntent().getStringArrayListExtra("labels");
        ids = getIntent().getStringArrayListExtra("ids");
        coords = getIntent().getDoubleArrayExtra("coordinates");
        if (names == null || names.isEmpty() || labels == null || labels.size() != names.size()
                || coords == null || coords.length != names.size() * 2) {
            finish();
            return;
        }
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        Button back = new Button(this);
        back.setText("返回地点");
        back.setOnClickListener(v -> finish());
        page.addView(back);
        status = new TextView(this);
        status.setPadding(16, 8, 16, 8);
        status.setText("地图定位 · " + names.size() + " 个高德坐标");
        page.addView(status);
        Button external = new Button(this);
        external.setText(names.size() == 1 ? "在高德地图打开" : "在高德地图打开第一处");
        external.setOnClickListener(v -> openExternal(0));
        page.addView(external);
        mapSurface = new FrameLayout(this);
        mapSurface.setBackgroundColor(0xffeef2f6);
        page.addView(mapSurface, new LinearLayout.LayoutParams(-1, 0, 1));
        Button itinerary = new Button(this);
        itinerary.setText("AI 行程");
        itinerary.setAllCaps(false);
        itinerary.setOnClickListener(v -> ItineraryActivity.chooseFrom(this, names, ids, routeCandidates()));
        FrameLayout.LayoutParams floating = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM);
        floating.setMargins(dp(16), dp(16), dp(16), dp(32));
        mapSurface.addView(itinerary, floating);
        setContentView(page);
        if (!getIntent().getBooleanExtra("configured", false)) {
            status.setText("未配置高德 Android 地图 Key。可在高德地图查看坐标。");
            return;
        }
        if (!sdkAbiPresent()) {
            status.setText("此设备不支持此版本的高德原生地图 SDK。可在高德地图查看坐标。");
            return;
        }
        if (getSharedPreferences("travel_amap", MODE_PRIVATE).getBoolean("sdk_consent", false)) initMap(state);
        else askConsent();
    }

    private ArrayList<ItineraryRoute.Stop> routeCandidates() {
        ArrayList<ItineraryRoute.Stop> stops = new ArrayList<>();
        boolean[] real = getIntent().getBooleanArrayExtra(REAL_COORDINATES);
        if (ids == null || ids.size() != names.size() || real == null || real.length != names.size()) return stops;
        for (int i = 0; i < names.size(); i++) {
            if (!real[i]) continue;
            try {
                stops.add(new ItineraryRoute.Stop(ids.get(i), names.get(i), coords[i * 2], coords[i * 2 + 1]));
            } catch (IllegalArgumentException invalid) { /* Do not attach untrusted coordinates. */ }
        }
        return stops;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static boolean sdkAbiPresent() {
        String architecture = System.getProperty("os.arch", "");
        return architecture.startsWith("arm") || architecture.equals("aarch64");
    }

    private void askConsent() {
        status.setText("启用应用内地图前，请先确认高德地图隐私条款。");
        new AlertDialog.Builder(this).setTitle("高德地图隐私")
                .setMessage("应用内地图由高德地图 SDK 提供，加载地图需联网。不授权定位权限，也不会使用你的当前位置。你可先查看高德隐私政策，再决定是否使用应用内地图。")
                .setNeutralButton("查看高德隐私政策", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://lbs.amap.com/api/compliance-center/protocols/privacy"))); }
                    catch (ActivityNotFoundException e) { Toast.makeText(this, "没有可打开网页的应用", Toast.LENGTH_SHORT).show(); }
                    status.setText("可返回本页后点「启用应用内地图」。");
                    addConsentButton();
                })
                .setNegativeButton("不同意", (d, w) -> {
                    status.setText("未启用应用内地图。"); addConsentButton();
                })
                .setPositiveButton("同意并继续", (d, w) -> {
                    getSharedPreferences("travel_amap", MODE_PRIVATE).edit().putBoolean("sdk_consent", true).apply();
                    initMap(null);
                }).setOnCancelListener(d -> addConsentButton()).show();
    }

    private void addConsentButton() {
        if (page.findViewWithTag("amapConsent") != null) return;
        Button button = new Button(this);
        button.setTag("amapConsent"); button.setText("启用应用内地图");
        button.setOnClickListener(v -> askConsent());
        page.addView(button);
    }

    private void initMap(Bundle state) {
        try {
            MapsInitializer.updatePrivacyShow(this, true, true);
            MapsInitializer.updatePrivacyAgree(this, true);
            mapView = new MapView(this);
            mapSurface.addView(mapView, 0, new FrameLayout.LayoutParams(-1, -1));
            mapView.onCreate(state);
            if (resumed) mapView.onResume();
            var map = mapView.getMap();
            status.setText("正在加载应用内高德地图 · " + names.size() + " 个点");
            map.setOnMapLoadedListener(() -> {
                if (mapView == null || isDestroyed()) return;
                status.setText("高德地图标记 · " + names.size() + " 个点");
                LatLngBounds.Builder bounds = LatLngBounds.builder();
                LatLng first = null;
                boolean hasDifferentPoint = false;
                for (int i = 0; i < names.size(); i++) {
                    LatLng point = new LatLng(coords[i * 2 + 1], coords[i * 2]);
                    if (first == null) first = point;
                    else if (!first.equals(point)) hasDifferentPoint = true;
                    bounds.include(point);
                    map.addMarker(new MarkerOptions().position(point).title(names.get(i)).snippet(labels.get(i)));
                }
                if (hasDifferentPoint)
                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), 64));
                else if (first != null)
                    map.moveCamera(CameraUpdateFactory.newLatLngZoom(first, 15f));
            });
        } catch (RuntimeException | LinkageError e) {
            if (mapView != null) {
                mapSurface.removeView(mapView);
                try { mapView.onDestroy(); } catch (RuntimeException | LinkageError ignored) { }
                mapView = null;
            }
            status.setText("无法初始化应用内地图。请检查 Android Key 或使用高德地图打开。");
        }
    }

    private void openExternal(int index) {
        Uri uri = Uri.parse("https://uri.amap.com/marker").buildUpon()
                .appendQueryParameter("position", coords[index * 2] + "," + coords[index * 2 + 1])
                .appendQueryParameter("name", names.get(index))
                .appendQueryParameter("coordinate", "gaode")
                .appendQueryParameter("callnative", "1").build();
        try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "没有可打开高德地图的应用", Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onResume() { super.onResume(); resumed = true; if (mapView != null) mapView.onResume(); }
    @Override protected void onPause() { resumed = false; if (mapView != null) mapView.onPause(); super.onPause(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state); if (mapView != null) mapView.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() { if (mapView != null) mapView.onDestroy(); super.onDestroy(); }
}
