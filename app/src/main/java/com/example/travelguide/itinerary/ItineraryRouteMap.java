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
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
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

/** Numbered stops and current-mode AMap road geometry, never an inferred connector. */
final class ItineraryRouteMap extends FrameLayout implements ItineraryEstimatePanel.RoadListener {
    private final Activity host;
    private final TextView state, roadStatus;
    private final RadioGroup modeControls;
    private final ItineraryRoads roads = new ItineraryRoads();
    private RouteEstimate.Mode mode = RouteEstimate.Mode.WALK;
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

        roadStatus = TravelUi.text(host, "", 14, TravelUi.SECONDARY, false);
        roadStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        roadStatus.setVisibility(View.GONE);
        modeControls = new RadioGroup(host);
        modeControls.setOrientation(LinearLayout.HORIZONTAL);
        modeControls.setVisibility(View.GONE);
        RadioButton walk = modeButton("步行路线"), drive = modeButton("驾车路线");
        modeControls.addView(walk, new RadioGroup.LayoutParams(0, -2, 1f));
        modeControls.addView(drive, new RadioGroup.LayoutParams(0, -2, 1f));
        modeControls.check(walk.getId());
        modeControls.setOnCheckedChangeListener((group, checked) -> {
            if (checked == walk.getId()) selectMode(RouteEstimate.Mode.WALK);
            if (checked == drive.getId()) selectMode(RouteEstimate.Mode.DRIVE);
        });
    }

    void addTo(LinearLayout parent) {
        parent.addView(modeControls);
        parent.addView(this, new LinearLayout.LayoutParams(-1, dp(208)));
        parent.addView(roadStatus);
    }

    private RadioButton modeButton(String title) {
        RadioButton button = new RadioButton(host);
        button.setId(View.generateViewId());
        button.setText(title);
        button.setTextColor(TravelUi.INK);
        return button;
    }

    void show(ItineraryRoute next) {
        if (closed || next == null || route == next) return;
        route = next;
        roads.show(next);
        modeControls.setVisibility(roads.legCount() > 0 ? View.VISIBLE : View.GONE);
        roadStatus.setVisibility(modeControls.getVisibility());
        if (mapView == null) startMap();
        if (ready) draw(true);
        else roadStatus.setText("高德底图就绪后才会绘制道路。");
    }

    private void selectMode(RouteEstimate.Mode next) {
        if (closed || mode == next) return;
        mode = next;
        if (ready) draw(true);
    }

    @Override public void onRouteQuery(RouteEstimate.Segment segment) {
        if (!closed && roads.reset(segment, mode) && ready) draw(false);
    }

    @Override public void onRoadResult(RouteEstimate.Segment segment, RouteEstimate.Mode resultMode,
            RouteEstimate.Result result) {
        if (closed) return;
        boolean first = resultMode == mode && roads.visible(mode).isEmpty();
        if (roads.receive(segment, resultMode, result) && ready && resultMode == mode) draw(first);
    }

    @Override public void onInvalidate() {
        if (closed) return;
        roads.clear();
        // Roads were only ever drawn once the map was ready, so an unready map has
        // no stale overlay or "已绘制" status to retract; draw() reports 未绘制 on load.
        if (ready) draw(false);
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
            AmapGate.useNightMap(view.getMap());
            view.getMap().getUiSettings().setZoomControlsEnabled(false);
            view.getMap().setOnMapLoadedListener(() -> host.runOnUiThread(() -> {
                if (closed || view != mapView) return;
                ready = true;
                removeCallbacks(timeout);
                draw(true);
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

    private void draw(boolean fit) {
        try {
            var map = mapView.getMap();
            map.clear();
            List<LatLng> points = new ArrayList<>();
            LatLngBounds.Builder bounds = LatLngBounds.builder();
            int number = 0;
            for (ItineraryRoute.Stop stop : route.stops()) {
                LatLng point = new LatLng(stop.latitude, stop.longitude);
                points.add(point);
                if (fit) bounds.include(point);
                map.addMarker(new MarkerOptions().position(point).title((++number) + ". " + stop.name)
                    .anchor(0.5f, 0.5f).icon(BitmapDescriptorFactory.fromBitmap(marker(number))));
            }
            int color = mode == RouteEstimate.Mode.WALK ? Color.rgb(101, 210, 187) : TravelUi.BLUE;
            List<RouteEstimate.Result> visible = roads.visible(mode);
            boolean distinct = points.stream().distinct().count() > 1;
            LatLng first = points.get(0);
            for (RouteEstimate.Result result : visible) {
                // One overlay per provider line. Do not connect steps or bridge missing data.
                for (List<RouteEstimate.Point> line : result.lines()) {
                    List<LatLng> coordinates = new ArrayList<>(line.size());
                    for (RouteEstimate.Point coordinate : line) {
                        LatLng point = new LatLng(coordinate.latitude(), coordinate.longitude());
                        coordinates.add(point);
                        if (fit) {
                            bounds.include(point);
                            distinct |= !first.equals(point);
                        }
                    }
                    map.addPolyline(new PolylineOptions().addAll(coordinates).color(color).width(dp(5)));
                }
            }
            if (fit) {
                if (distinct) map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), dp(26)));
                else map.moveCamera(CameraUpdateFactory.newLatLngZoom(first, 15f));
            }
            String transport = mode == RouteEstimate.Mode.WALK ? "步行" : "驾车";
            roadStatus.setText(visible.isEmpty() ? "未绘制" + transport + "路线，地图只显示站点。"
                : "已绘制 " + visible.size() + " / " + roads.legCount() + " 段高德" + transport + "路线。");
            mapView.setVisibility(View.VISIBLE);
            state.setVisibility(View.GONE);
        } catch (RuntimeException | LinkageError ignored) {
            // If a failed draw left partial or obsolete overlays, do not present the map as a result.
            if (mapView != null) mapView.setVisibility(View.INVISIBLE);
            roadStatus.setText("暂未绘制道路。");
            stateText("暂时无法绘制地图，仍可编辑下方列表。");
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
        paint.setColor(TravelUi.ON_ACTION);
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
