package com.example.travelguide.places;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.MapView;
import com.amap.api.maps.MapsInitializer;
import com.amap.api.maps.model.LatLng;
import com.example.travelguide.ui.TravelUi;

/** Owns the live AMap surface and reports honest disabled states without creating a fake map. */
public final class TravelMapPanel extends FrameLayout {
    private static final String CONSENT_STORE = "travel_amap";
    private static final String CONSENT_KEY = "sdk_consent";
    private static final String MAP_STATE = "home_native_map";
    private static final String PRIVACY = "https://lbs.amap.com/api/compliance-center/protocols/privacy";
    private static final long LOAD_WAIT_MS = 12_000L;

    private final Activity host;
    private final Button state;
    private final Runnable loadTimeout = this::slowLoad;
    private MapView mapView;
    private boolean resumed, destroyed, ready;

    public TravelMapPanel(Activity host, Bundle savedState) {
        super(host);
        this.host = host;
        setBackgroundColor(0xffeaf0f4);
        state = new Button(host);
        TravelUi.soften(host, state, TravelUi.WHITE, TravelUi.INK, 20);
        LayoutParams center = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.CENTER);
        addView(state, center);
        if (!hasConfiguredKey()) {
            state("高德地图未配置", v -> details("高德地图未配置",
                "此测试包没有高德 Android SDK Key。需用绑定应用包名和签名的 Key 重新构建。"));
        } else if (!supportsMapAbi()) {
            state("此设备不支持原生地图", v -> details("暂不能显示高德地图",
                "当前地图 SDK 只随应用提供 ARM 原生库，请使用支持的安卓设备。"));
        } else if (hasConsent()) {
            startMap(savedState == null ? null : savedState.getBundle(MAP_STATE));
        } else {
            state("启用高德地图", v -> askConsent());
        }
    }

    private void askConsent() {
        new AlertDialog.Builder(host)
            .setTitle("高德地图")
            .setMessage("本页使用高德地图 SDK 联网加载地图，不读取当前位置。请查看高德隐私政策后决定是否启用。")
            .setNeutralButton("隐私政策", (d, w) -> {
                try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY))); }
                catch (ActivityNotFoundException e) {
                    Toast.makeText(host, "没有可打开政策的浏览器", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("暂不启用", null)
            .setPositiveButton("同意并启用", (d, w) -> {
                host.getSharedPreferences(CONSENT_STORE, Context.MODE_PRIVATE)
                    .edit().putBoolean(CONSENT_KEY, true).apply();
                startMap(null);
            }).show();
    }

    private void startMap(Bundle restoredState) {
        if (destroyed || mapView != null || !hasConfiguredKey() || !supportsMapAbi() || !hasConsent()) return;
        ready = false;
        state("地图加载中", v -> details("正在加载", "地图绘制需要网络。"));
        MapView candidate = null;
        try {
            Context app = host.getApplicationContext();
            MapsInitializer.updatePrivacyShow(app, true, true);
            MapsInitializer.updatePrivacyAgree(app, true);
            candidate = new MapView(host);
            candidate.onCreate(restoredState);
            MapView current = candidate;
            mapView = candidate;
            var map = candidate.getMap();
            map.getUiSettings().setZoomControlsEnabled(false);
            map.getUiSettings().setMyLocationButtonEnabled(false);
            if (restoredState == null) {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(30.2505, 120.1505), 12f));
            }
            map.setOnMapLoadedListener(() -> host.runOnUiThread(() -> {
                if (!destroyed && mapView == current) {
                    ready = true;
                    removeCallbacks(loadTimeout);
                    state.setVisibility(View.GONE);
                }
            }));
            addView(candidate, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            if (resumed) {
                candidate.onResume();
                if (!ready) postDelayed(loadTimeout, LOAD_WAIT_MS);
            }
        } catch (RuntimeException | LinkageError error) {
            mapView = null;
            release(candidate);
            retry();
        }
    }

    private void slowLoad() {
        if (!ready && resumed && mapView != null) retry();
    }

    private void retry() {
        state("重试地图", v -> {
            MapView old = mapView;
            mapView = null;
            release(old);
            startMap(null);
        });
    }

    public void resumeMap() {
        resumed = true;
        if (mapView == null) return;
        mapView.onResume();
        if (!ready) {
            removeCallbacks(loadTimeout);
            postDelayed(loadTimeout, LOAD_WAIT_MS);
        }
    }

    public void pauseMap() {
        resumed = false;
        removeCallbacks(loadTimeout);
        if (mapView != null) mapView.onPause();
    }

    public void saveMap(Bundle state) {
        if (mapView == null) return;
        Bundle saved = new Bundle();
        mapView.onSaveInstanceState(saved);
        state.putBundle(MAP_STATE, saved);
    }

    public void destroyMap() {
        destroyed = true;
        removeCallbacks(loadTimeout);
        MapView old = mapView;
        mapView = null;
        release(old);
    }

    private void release(MapView view) {
        if (view == null) return;
        removeView(view);
        try { view.onDestroy(); }
        catch (RuntimeException | LinkageError ignored) { /* A failed map initialization may not have a renderer. */ }
    }

    private boolean hasConsent() {
        return host.getSharedPreferences(CONSENT_STORE, Context.MODE_PRIVATE).getBoolean(CONSENT_KEY, false);
    }

    private boolean hasConfiguredKey() {
        try {
            ApplicationInfo info = host.getPackageManager().getApplicationInfo(host.getPackageName(),
                PackageManager.GET_META_DATA);
            String key = info.metaData == null ? null : info.metaData.getString("com.amap.api.v2.apikey");
            return key != null && !key.trim().isEmpty();
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        }
    }

    private static boolean supportsMapAbi() {
        String arch = System.getProperty("os.arch", "");
        return arch.startsWith("arm") || arch.equals("aarch64");
    }

    private void state(String title, OnClickListener click) {
        state.setText(title);
        state.setOnClickListener(click);
        state.setVisibility(View.VISIBLE);
    }

    private void details(String title, String content) {
        new AlertDialog.Builder(host).setTitle(title).setMessage(content).setPositiveButton("关闭", null).show();
    }
}
