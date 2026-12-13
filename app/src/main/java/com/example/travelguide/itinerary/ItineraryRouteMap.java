package com.example.travelguide.itinerary;

import android.app.Activity;
import android.os.Bundle;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewOutlineProvider;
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
import com.example.travelguide.ui.GlassDetails;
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
    private List<RouteEstimate.Segment> shownSegments = List.of();
    // Pin label per stop id (#356): day-within-day under a saved
    // layout, plain sequence otherwise; supplied by the activity,
    // which owns the layout, so pins never renumber by route order.
    private java.util.Map<String, String> labels = java.util.Map.of();
    private boolean resumed, ready, closed;
    // The created SDK view never sent its loaded callback within
    // the wait (#707): the status offers an in-place reload and
    // returning to the page recreates the base map instead of
    // re-waiting on that instance. Only the SDK view is replaced;
    // the prepared route, mode and edits below stay as they are.
    private boolean loadTimedOut;
    // A draw that threw after the base map was ready (#430): the
    // map is hidden rather than half-drawn, but the prepared route
    // is still owed one redraw when the page resumes — the SDK may
    // have recovered meanwhile. failedFit keeps the failed draw's
    // framing intent, so a failed first frame still frames on retry
    // and a failed mode switch still keeps the user's camera. A
    // partial draw that missed a stop (#604) arms the same debt
    // but keeps the drawn roads and stops visible.
    private boolean drawFailed, failedFit;
    // The user dragged/pinched the camera on this trip (#425): the
    // first road result must not yank it back to the whole route.
    private boolean userMovedCamera;
    private static final String MAP_STATE = "history_route_map";
    private static final String MODE_STATE = "history_route_map_mode";
    private static final String USER_MOVED_STATE = "history_route_map_user_moved";
    // SDK map state from the previous instance (camera included) and
    // whether the first draw still owes it an un-refitted frame (#340).
    private final Bundle restoredMapState;
    private boolean cameraRestoredPending;
    private final Runnable timeout = () -> {
        if (ready || closed) return;
        loadTimedOut = true;
        showLoadTimeout();
    };

    private void showLoadTimeout() {
        stateText("地图尚未加载，可先编辑下方站点。点击重新加载。");
        state.setClickable(true);
    }

    private final RadioButton walkButton, driveButton;

    ItineraryRouteMap(Activity activity, Bundle savedState) {
        super(activity);
        host = activity;
        restoredMapState = savedState == null ? null : savedState.getBundle(MAP_STATE);
        cameraRestoredPending = restoredMapState != null;
        // The walk/drive choice is the user's, not the SDK's: carry it
        // across recreation like the camera (#460). A fresh open has no
        // saved mode and keeps the walking default; no road data is
        // persisted, only which mode to ask for again.
        // The restored camera is the user's framing only if they
        // moved it (#637): carry that fact with the camera, or the
        // first road result after recreation frames the whole route
        // and yanks the restored local view away, unlike the same
        // query without rotation (#425). State saved before this
        // key existed defaults to preserving the restored framing.
        userMovedCamera = savedState != null && savedState.getBoolean(
            USER_MOVED_STATE, restoredMapState != null);
        String savedMode = savedState == null ? null : savedState.getString(MODE_STATE);
        if (RouteEstimate.Mode.DRIVE.name().equals(savedMode)) {
            mode = RouteEstimate.Mode.DRIVE;
        }
        // Lake-wash backdrop under the map; rounded sheet-like corners.
        setBackground(TravelUi.mapBackdrop());
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(28));
            }
        });
        setElevation(dp(3));
        state = TravelUi.text(host, "正在读取地图行程…", 13, TravelUi.INK, false);
        state.setGravity(Gravity.CENTER);
        state.setPadding(dp(16), dp(10), dp(16), dp(10));
        state.setBackground(TravelUi.glass(host, 20));
        state.setElevation(dp(5));
        LayoutParams stateSpace = new LayoutParams(-2, -2, Gravity.CENTER);
        stateSpace.setMargins(dp(24), 0, dp(24), 0);
        addView(state, stateSpace);
        // In-place reload after a load timeout (#707); inert in
        // every other state, where the status is only a label.
        state.setOnClickListener(v -> {
            if (loadTimedOut && !ready) retryLoad();
        });

        // Glass segmented control floating over the map surface.
        modeControls = new RadioGroup(host);
        modeControls.setOrientation(LinearLayout.HORIZONTAL);
        modeControls.setVisibility(View.GONE);
        modeControls.setBackground(TravelUi.glass(host, 22));
        modeControls.setElevation(dp(5));
        modeControls.setPadding(dp(4), dp(4), dp(4), dp(4));
        walkButton = modeButton("步行路线");
        driveButton = modeButton("驾车路线");
        modeControls.addView(walkButton, new RadioGroup.LayoutParams(0, -2, 1f));
        modeControls.addView(driveButton, new RadioGroup.LayoutParams(0, -2, 1f));
        modeControls.check(mode == RouteEstimate.Mode.DRIVE
            ? driveButton.getId() : walkButton.getId());
        refreshModeButtons();
        modeControls.setOnCheckedChangeListener((group, checked) -> {
            refreshModeButtons();
            if (checked == walkButton.getId()) selectMode(RouteEstimate.Mode.WALK);
            if (checked == driveButton.getId()) selectMode(RouteEstimate.Mode.DRIVE);
        });
        LayoutParams modeSpace = new LayoutParams(dp(220), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        modeSpace.topMargin = dp(76);
        addView(modeControls, modeSpace);

        // Glass chip reporting drawn roads, bottom-left over the map.
        roadStatus = TravelUi.text(host, "", 13, TravelUi.INK, false);
        roadStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        roadStatus.setVisibility(View.GONE);
        roadStatus.setBackground(TravelUi.glass(host, 16));
        roadStatus.setElevation(dp(5));
        roadStatus.setPadding(dp(12), dp(7), dp(12), dp(7));
        LayoutParams roadSpace = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        roadSpace.setMargins(dp(14), 0, dp(14), dp(44));
        addView(roadStatus, roadSpace);
        // Tapping the status redraws what is owed (#604): the same
        // bounded retry resume() performs, on demand. The saved
        // route and visit state are never touched by a redraw.
        roadStatus.setOnClickListener(v -> {
            if (drawFailed && ready && route != null && !closed)
                draw(failedFit && !userMovedCamera);
        });
    }

    void addTo(FrameLayout parent, int heightDp) {
        parent.addView(this, new FrameLayout.LayoutParams(-1, dp(heightDp), Gravity.TOP));
    }

    private RadioButton modeButton(String title) {
        RadioButton button = new RadioButton(host);
        button.setId(View.generateViewId());
        button.setText(title);
        button.setTextSize(13);
        button.setGravity(Gravity.CENTER);
        button.setButtonDrawable((android.graphics.drawable.Drawable) null);
        button.setPadding(dp(10), dp(8), dp(10), dp(8));
        button.setMinimumHeight(dp(40));
        return button;
    }

    private void refreshModeButtons() {
        for (RadioButton button : new RadioButton[]{walkButton, driveButton}) {
            boolean selected = button.isChecked();
            button.setTextColor(selected ? TravelUi.BLUE : TravelUi.INK);
            button.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            button.setBackground(selected ? TravelUi.fill(0xe6ffffff, dp(18)) : null);
        }
    }

    /**
     * Segments are the exact legs the road query offers (same-day
     * neighbours with a saved layout); the map registers those, never
     * the original route adjacency, or valid same-day geometry would
     * be discarded on arrival (#210). Re-rendering the same route and
     * legs is a no-op so results never refit the camera.
     */
    void show(ItineraryRoute next, List<RouteEstimate.Segment> segments,
            java.util.Map<String, String> stopLabels, boolean sameVersionReload) {
        if (closed || next == null) return;
        // A map that never started (transient SDK failure, #461) must
        // not short-circuit: fall through so startMap() is retried.
        if (route == next && shownSegments.equals(segments)
                && labels.equals(stopLabels) && mapView != null) return;
        // A different trip frames afresh; re-rendering this one
        // keeps the user's camera (#425). The first show after
        // recreation also carries a fresh route object for the
        // same trip, so it must not clear the restored manual
        // framing (#637); only switching away from a trip this
        // instance already showed resets it.
        if (sameVersionReload) {
            // Reload parses fresh objects (#842). Keep manual framing, but
            // let an untouched camera fit a restored replacement stop.
            if (ready && userMovedCamera) cameraRestoredPending = true;
        } else if (route != null && route != next
                && !route.toJson().equals(next.toJson())) userMovedCamera = false;
        // Saving the order already on screen reads the route back as
        // a fresh object with identical content (#857): that is not
        // switching trips, so the manual camera survives the save.
        // Only genuinely different stops/order frame afresh.
        route = next;
        shownSegments = List.copyOf(segments);
        labels = java.util.Map.copyOf(stopLabels);
        roads.show(segments);
        modeControls.setVisibility(roads.legCount() > 0 ? View.VISIBLE : View.GONE);
        roadStatus.setVisibility(modeControls.getVisibility());
        if (mapView == null) startMap();
        // Updated day labels/legs on the same trip must not refit
        // a camera the user moved while the visit was being saved.
        if (ready) draw(!userMovedCamera);
        else roadStatus.setText("高德底图就绪后才会绘制道路。");
    }

    private void selectMode(RouteEstimate.Mode next) {
        if (closed || mode == next) return;
        mode = next;
        // Comparing modes on the same trip must not yank a manually
        // zoomed camera back to the whole route, especially when
        // neither mode has drawn roads yet (#346). First show / map
        // load still frame the trip.
        if (ready) draw(false);
    }

    @Override public void onRouteQuery(RouteEstimate.Segment segment) {
        if (!closed && roads.reset(segment, mode) && ready) draw(false);
    }

    @Override public void onRoadResult(RouteEstimate.Segment segment, RouteEstimate.Mode resultMode,
            RouteEstimate.Result result) {
        if (closed) return;
        boolean first = resultMode == mode && roads.visible(mode).isEmpty();
        if (roads.receive(segment, resultMode, result) && ready && resultMode == mode) draw(ItineraryRoads.fitOnFirstRoad(first, userMovedCamera));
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
            loadTimedOut = false;
            view.onCreate(restoredMapState);
            // Keep vertical map drags from being stolen by the surrounding ScrollView.
            view.setOnTouchListener((v, event) -> {
                // Drag/pinch means the framing is the user's now
                // (#425); a plain tap does not move the camera.
                if (event.getActionMasked() == MotionEvent.ACTION_MOVE)
                    userMovedCamera = true;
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

    /** Carries the SDK camera across recreation, like the home map. */
    void saveMap(Bundle state) {
        state.putString(MODE_STATE, mode.name());
        state.putBoolean(USER_MOVED_STATE, userMovedCamera);
        if (mapView == null) return;
        Bundle saved = new Bundle();
        mapView.onSaveInstanceState(saved);
        state.putBundle(MAP_STATE, saved);
    }

    private void draw(boolean fit) {
        // First draw after recreation keeps the restored camera; only
        // a first open (no saved state) frames the whole route (#340).
        if (cameraRestoredPending) {
            cameraRestoredPending = false;
            fit = false;
        }
        try {
            var map = mapView.getMap();
            map.clear();
            List<LatLng> points = new ArrayList<>();
            LatLngBounds.Builder bounds = LatLngBounds.builder();
            int missingStops = 0;
            for (ItineraryRoute.Stop stop : route.stops()) {
                LatLng point = new LatLng(stop.latitude, stop.longitude);
                points.add(point);
                if (fit) bounds.include(point);
                String label = labels.getOrDefault(stop.id, "?");
                // Glass pin with the stop label in its white core; title/tap unchanged.
                // addMarker returns null when the SDK swallows a
                // renderer failure (#604), like addPolyline (#255):
                // count the miss instead of presenting the draw as
                // complete while a stop has no number or marker.
                if (map.addMarker(new MarkerOptions().position(point).title(label + ". " + stop.name)
                    .anchor(0.5f, 1f).icon(BitmapDescriptorFactory.fromBitmap(
                        GlassDetails.glassPin(host, label, false)))) == null)
                    missingStops++;
            }
            int color = mode == RouteEstimate.Mode.WALK ? Color.rgb(0, 124, 111) : TravelUi.BLUE;
            List<RouteEstimate.Result> visible = roads.visible(mode);
            boolean distinct = points.stream().distinct().count() > 1;
            LatLng first = points.get(0);
            int drawnLegs = 0;
            for (RouteEstimate.Result result : visible) {
                // One overlay per provider line. Do not connect steps or bridge missing data.
                List<Boolean> overlaysAdded = new ArrayList<>();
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
                    // addPolyline returns null when the SDK swallows a
                    // renderer failure (#255); only added overlays count.
                    overlaysAdded.add(map.addPolyline(
                        new PolylineOptions().addAll(coordinates).color(color).width(dp(5))) != null);
                }
                if (ItineraryRoads.legDrawn(overlaysAdded)) drawnLegs++;
            }
            if (fit) {
                if (distinct) map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), dp(26)));
                else map.moveCamera(CameraUpdateFactory.newLatLngZoom(first, 15f));
            }
            String transport = mode == RouteEstimate.Mode.WALK ? "步行" : "驾车";
            roadStatus.setText(ItineraryRoads.drawStatus(
                drawnLegs, visible.size(), roads.legCount(), transport, missingStops));
            // A missing stop is reported even with no road legs,
            // where the status chip is otherwise hidden (#604).
            if (missingStops > 0) roadStatus.setVisibility(View.VISIBLE);
            else roadStatus.setVisibility(modeControls.getVisibility());
            mapView.setVisibility(View.VISIBLE);
            state.setVisibility(View.GONE);
            // Keep what drew; a partial draw is not a complete
            // success, so it joins the existing draw recovery
            // (#430): resume (or tapping the status) redraws once
            // with this draw's fit intent. That covers a missing
            // stop (#604) and a found road whose polyline the SDK
            // could not create (#638) alike -- the geometry is
            // already cached, so the redraw needs no new query.
            // No road found at all is not redraw debt.
            drawFailed = missingStops > 0 || drawnLegs < visible.size();
            failedFit = fit;
        } catch (RuntimeException | LinkageError ignored) {
            drawFailed = true;
            failedFit = fit;
            // If a failed draw left partial or obsolete overlays, do not present the map as a result.
            if (mapView != null) mapView.setVisibility(View.INVISIBLE);
            roadStatus.setText("暂未绘制道路。");
            stateText("暂时无法绘制地图，仍可编辑下方列表。");
        }
    }

    /**
     * Recreates only the base map after a load timeout (#707).
     * The replaced instance's late loaded callback is ignored by
     * the view-identity check in startMap, so it cannot mark the
     * new instance ready or draw over it.
     */
    private void retryLoad() {
        if (closed || ready || route == null) return;
        loadTimedOut = false;
        releaseMap();
        startMap();
        if (mapView == null && !closed) {
            // Gate/creation failed again: keep the tap-to-retry
            // armed on the failure message startMap just showed.
            loadTimedOut = true;
            state.setText(state.getText() + "点击重新加载。");
            state.setClickable(true);
        }
    }

    void resume() {
        resumed = true;
        if (loadTimedOut && mapView != null && !ready && !closed && route != null) {
            // Returning after a timeout recreates the base map
            // (#707) instead of re-arming the wait on the instance
            // that never called back.
            retryLoad();
            return;
        }
        if (mapView == null) {
            // Returning to the page retries a failed SDK start (#461);
            // startMap re-checks key/ABI/consent, and the edits below
            // the map are not touched either way.
            if (!closed && route != null) startMap();
            return;
        }
        mapView.onResume();
        if (!ready) postDelayed(timeout, 12_000);
        // Bounded retry (#430): one redraw per resume of the route
        // already prepared — no new road query, no page rebuild.
        // Success clears drawFailed; another throw re-arms it for
        // the next resume instead of looping here.
        else if (drawFailed && route != null && !closed) draw(failedFit && !userMovedCamera);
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
        // Only the timeout (and a failed reload) arms the tap;
        // every other status is a plain label.
        state.setClickable(false);
    }
    private int dp(int n) { return TravelUi.dp(host, n); }
}
