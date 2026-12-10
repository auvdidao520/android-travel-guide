package com.example.travelguide.itinerary;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.TextureMapView;
import com.amap.api.maps.MapsInitializer;
import com.amap.api.maps.model.BitmapDescriptorFactory;
import com.amap.api.maps.model.LatLng;
import com.amap.api.maps.model.LatLngBounds;
import com.amap.api.maps.model.MarkerOptions;
import com.amap.api.maps.model.PolylineOptions;
import com.example.travelguide.places.AmapGate;
import com.example.travelguide.ui.TravelUi;

import java.util.ArrayList;
import java.util.List;

/** AMap renders numbered stops and straight order lines only when the real base map is ready. */
final class ItineraryRouteMap extends FrameLayout {
    private final Activity host;
    private final TextView state;
    private TextureMapView mapView;
    private ItineraryRoute route;
    private boolean resumed, ready, closed;
    private final Runnable timeout = () -> {
        if (!ready && !closed) stateText("地图尚未加载，可先编辑下方站点。");
    };

    ItineraryRouteMap(Activity activity) {
        super(activity);
        host = activity;
        setBackgroundColor(TravelUi.BACKGROUND);
        state = TravelUi.text(host, "正在读取地图行程…", 14, TravelUi.SECONDARY, false);
        state.setGravity(Gravity.CENTER);
        state.setPadding(dp(15), dp(10), dp(15), dp(10));
        state.setBackgroundColor(TravelUi.BACKGROUND);
        addView(state, new LayoutParams(-1, -2, Gravity.CENTER));
    }

    void show(ItineraryRoute next) {
        if (closed || next == null || route == next) return;
        route = next;
        if (mapView == null) startMap();
        else if (ready) draw();
    }

    private void startMap() {
        if (!AmapGate.hasConfiguredKey(host)) { stateText("高德底图未配置，仍可编辑下方站点。"); return; }
        if (!AmapGate.supportsMapAbi()) {
            stateText("此设备不支持当前地图 SDK，仍可编辑站点。");
            return;
        }
        if (!AmapGate.hasConsent(host)) {
            stateText("请先在「出行」启用高德地图。你仍可编辑下方站点。");
            return;
        }
        try {
            Context app = host.getApplicationContext();
            MapsInitializer.updatePrivacyShow(app, true, true);
            MapsInitializer.updatePrivacyAgree(app, true);
            // TextureMapView (not the GLSurfaceView-backed MapView): this map sits inside a
            // ScrollView, where AMap recommends TextureMapView to avoid scroll black-screen
            // and surface punch-through.
            TextureMapView view = new TextureMapView(host);
            mapView = view;
            view.onCreate(null);
            // Keep vertical map drags from being stolen by the surrounding ScrollView.
            view.setOnTouchListener((v, event) -> {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(
                        event.getActionMasked() != MotionEvent.ACTION_UP
                            && event.getActionMasked() != MotionEvent.ACTION_CANCEL);
                }
                return false;
            });
            addView(view, 0, new LayoutParams(-1, -1));
            view.getMap().getUiSettings().setZoomControlsEnabled(false);
            view.getMap().setOnMapLoadedListener(() -> host.runOnUiThread(() -> {
                if (closed || view != mapView) return;
                ready = true;
                removeCallbacks(timeout);
                draw();
            }));
            stateText("正在加载高德地图…");
            if (resumed) {
                view.onResume();
                postDelayed(timeout, 12_000);
            }
        } catch (RuntimeException | LinkageError ignored) {
            releaseMap();
            stateText("无法加载高德底图，可先编辑下方站点。");
        }
    }

    private void draw() {
        try {
            var map = mapView.getMap();
            map.clear();
            List<LatLng> points = new ArrayList<>();
            LatLngBounds.Builder bounds = LatLngBounds.builder();
            int number = 0;
            for (ItineraryRoute.Stop stop : route.stops()) {
                LatLng point = new LatLng(stop.latitude, stop.longitude);
                points.add(point);
                bounds.include(point);
                map.addMarker(new MarkerOptions().position(point).title((++number) + ". " + stop.name)
                    .anchor(0.5f, 0.5f).icon(BitmapDescriptorFactory.fromBitmap(marker(number))));
            }
            if (points.size() > 1) {
                map.addPolyline(new PolylineOptions().addAll(points).color(TravelUi.BLUE).width(dp(3)));
            }
            if (points.stream().distinct().count() > 1)
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), dp(30)));
            else map.moveCamera(CameraUpdateFactory.newLatLngZoom(points.get(0), 15f));
            state.setVisibility(View.GONE);
        } catch (RuntimeException | LinkageError ignored) {
            stateText("未能绘制地图站点，仍可编辑下方列表。");
        }
    }

    private Bitmap marker(int number) {
        int size = dp(29);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float center = size / 2f;
        paint.setColor(Color.WHITE);
        canvas.drawCircle(center, center, center, paint);
        paint.setColor(TravelUi.BLUE);
        canvas.drawCircle(center, center, center - dp(2), paint);
        paint.setColor(Color.WHITE);
        paint.setTextSize(dp(16));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(Integer.toString(number), center, center - (paint.ascent() + paint.descent()) / 2, paint);
        return bitmap;
    }

    void resume() {
        resumed = true;
        if (mapView == null) return;
        mapView.onResume();
        if (!ready) postDelayed(timeout, 12_000);
    }
    void pause() {
        resumed = false;
        removeCallbacks(timeout);
        if (mapView != null) mapView.onPause();
    }
    void destroy() { closed = true; releaseMap(); }
    private void releaseMap() {
        removeCallbacks(timeout);
        TextureMapView old = mapView;
        mapView = null;
        ready = false;
        if (old == null) return;
        removeView(old);
        try { old.onDestroy(); } catch (RuntimeException | LinkageError ignored) { }
    }
    private void stateText(String message) {
        state.setText(message);
        state.setVisibility(View.VISIBLE);
    }
    private int dp(int n) { return TravelUi.dp(host, n); }
}
