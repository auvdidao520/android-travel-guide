package com.example.travelguide.places;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.amap.api.maps.AMap;
import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.TextureMapView;
import com.amap.api.maps.CoordinateConverter;
import com.amap.api.maps.model.LatLng;
import com.amap.api.maps.model.Marker;
import com.amap.api.maps.model.BitmapDescriptorFactory;
import com.amap.api.maps.model.MarkerOptions;
import com.example.travelguide.R;
import com.example.travelguide.itinerary.AmapRouteHandoff;
import com.example.travelguide.itinerary.ItineraryActivity;
import com.example.travelguide.itinerary.NextStopBar;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/** Owns the live AMap surface and reports honest disabled states without creating a fake map. */
public final class TravelMapPanel extends FrameLayout {
    private com.example.travelguide.itinerary.TripMapPreview trip;
    private final java.util.List<Marker> tripMarkers = new java.util.ArrayList<>();
    private final java.util.List<com.amap.api.maps.model.Polyline> tripLines = new java.util.ArrayList<>();
    private boolean tripPending;
    private final TripCameraState tripCamera;
    private static final String MAP_STATE = "home_native_map";
    private static final long LOAD_WAIT_MS = 12_000L;
    private static final String PIN_OPEN = "home_travel_pins_open";
    private static final String PIN_DRAFT_LAT = "home_pin_draft_lat";
    private static final String PIN_DRAFT_LNG = "home_pin_draft_lng";
    private static final String PIN_DRAFT_NAME = "home_pin_draft_name";
    private static final String PIN_DRAFT_NOTE = "home_pin_draft_note";
    private static final String PIN_SAVING = "home_pin_saving";
    private static final String PIN_SAVE_ID = "home_pin_save_id";
    private static final String TRIP_CAMERA_USER_MOVED = "home_trip_camera_user_moved";
    private static final String TRIP_CAMERA_ROUTE = "home_trip_camera_route";
    private static final String TRIP_BAR_EXPANDED = "home_trip_bar_expanded";
    // The draft this page is showing (#863): route + revision ride
    // in saved state so a process reclaimed during external
    // navigation restores the stops and next-stop entry stops-only
    // instead of an empty map. Roads stay in-process only.
    private static final String TRIP_ROUTE = "home_trip_route";
    private static final String TRIP_REVISION = "home_trip_revision";
    private static final String LOCATE_PENDING = "home_locate_pending";
    private static final String MOVED_SINCE_LOCATE = "home_moved_since_locate";
    private static final String DEVICE_OWNER = "device-local";
    private static final int OPEN_PIN_FILE = 7712;
    private static final int LOCATE_PERMISSION = 7713;

    private final Activity host;
    private final Button state;
    private final FrameLayout mapSurface;
    private final LinearLayout pinPanel;
    private final View pinSheet;
    private final View tripBarWrap;
    private final TextView tripSummary;
    private final View tripChevron;
    private final LinearLayout tripExpanded;
    private final ScrollView tripDetails;
    private boolean tripBarExpanded;
    private final View stateWrap;
    private final LinearLayout pinRows;
    private final Button pinToggle;
    private final View locateControl;
    private final ImageButton locateButton;
    private final HomeLocation locator;
    private final LocationMarkerState<Marker> locationMarker =
        new LocationMarkerState<>(Marker::remove);
    // Only request and camera flags survive recreation, never a coordinate.
    private final PendingLocate pendingLocate = new PendingLocate();
    private final Button importButton;
    private final TextView pinStatus;
    // Pin-load state apart from base-map readiness, so the map
    // finishing loading cannot overwrite a pin-read failure (#245).
    private final TravelPinStatus pinStatusState = new TravelPinStatus();
    private final PlaceStore pinStore;
    private static final ExecutorService pinIo = PlacesWorkQueues.Pins.local;
    private final Map<String, Marker> markers = new HashMap<>();
    private List<Place> pins = new ArrayList<>();
    private String selectedPinId;
    private final Runnable loadTimeout = this::slowLoad;
    private TextureMapView mapView;
    private final LinearLayout dock;
    private View header;
    // Compact-height chrome: only detail viewports yield space.
    private final ScrollView pinScroll;
    private boolean headerHiddenForPanels;
    private AlertDialog dialog;
    // Unsubmitted add-pin draft (#337): position plus typed text, kept
    // outside the dialog closure so saveMap can carry it across
    // recreation and the editor reopens with it. Null lat = no draft.
    private Double pinDraftLat, pinDraftLng;
    private String pinDraftName = "", pinDraftNote = "";
    // The draft above was submitted and its write has not settled
    // (#440): distinct from an unsubmitted draft, so recreation waits
    // for the retained outcome instead of reopening a second editor,
    // and a failure can hand the same form back for retry.
    private boolean pinSaving;
    // Operation id of the submitted save above (#570), restored
    // across recreation so its outcome settles only this draft.
    private long pinSaveId;
    private boolean resumed, destroyed, ready;
    // The panel now on screen, so an import finishing on a panel
    // destroyed by rotation can hand its outcome to its successor
    // instead of dropping it (#350). Weak: never keeps a panel alive.
    private static java.lang.ref.WeakReference<TravelMapPanel> currentPanel;

    public TravelMapPanel(Activity host, Bundle savedState) {
        super(host);
        this.host = host;
        // Rotation recreates this panel in the same process: pick up the trip
        // the previous panel was showing so drawTrip() redraws the same stops
        // and road lines once the base map loads (#95).
        trip = com.example.travelguide.itinerary.TripMapPreview.retained();
        if (trip == null && savedState != null
                && savedState.containsKey(TRIP_ROUTE)) {
            // The process died (e.g. during external navigation) and
            // this page came back before any chat (#863): restore
            // the draft it was showing, stops-only with the roads
            // honestly marked unrestored, instead of losing the
            // stops, trip bar and next-stop entry without a word.
            trip = com.example.travelguide.itinerary.TripMapPreview
                .restoreSavedTrip(savedState.getString(TRIP_ROUTE),
                    savedState.getString(TRIP_REVISION));
        }
        tripPending = trip != null;
        // The saved camera lock belongs to the route it was set on
        // (#837): if the session swapped a stop while this panel
        // was gone, the retained route is a different one and must
        // frame itself, not inherit the old route's lock.
        tripCamera = new TripCameraState(trip == null ? null : trip.route(),
            savedState != null && TripCameraState.restoredUserMoved(
                savedState.getString(TRIP_CAMERA_ROUTE), routeKey(trip),
                savedState.getBoolean(TRIP_CAMERA_USER_MOVED)),
            savedState != null && savedState.getBoolean(MOVED_SINCE_LOCATE));
        // Same retained draft after recreation: keep the trip bar as
        // the user left it instead of folding the stops away (#339).
        tripBarExpanded = trip != null && savedState != null
            && savedState.getBoolean(TRIP_BAR_EXPANDED);
        pendingLocate.restore(savedState != null && savedState.getBoolean(LOCATE_PENDING));
        if (savedState != null && savedState.containsKey(PIN_DRAFT_LAT)) {
            pinDraftLat = savedState.getDouble(PIN_DRAFT_LAT);
            pinDraftLng = savedState.getDouble(PIN_DRAFT_LNG);
            pinDraftName = savedState.getString(PIN_DRAFT_NAME, "");
            pinDraftNote = savedState.getString(PIN_DRAFT_NOTE, "");
            pinSaving = savedState.getBoolean(PIN_SAVING);
            pinSaveId = savedState.getLong(PIN_SAVE_ID);
        }
        pinStore = new PlaceStore(host.getApplicationContext(), DEVICE_OWNER);
        currentPanel = new java.lang.ref.WeakReference<>(this);
        locator = new HomeLocation(host);
        mapSurface = new FrameLayout(host);
        mapSurface.setBackground(TravelUi.mapBackdrop());
        addView(mapSurface, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        dock = TravelUi.column(host);
        LayoutParams lower = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lower.setMargins(dp(15), 0, dp(15), dp(9));
        addView(dock, lower);


        pinToggle = button("", v -> togglePins(pinPanelIsClosed()));
        TravelUi.soften(host, pinToggle, 0x00ffffff, TravelUi.BLUE, 26);
        pinToggle.setTextSize(14);
        pinToggle.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        pinToggle.setMinHeight(dp(44));
        pinToggle.setPadding(dp(18), dp(4), dp(18), dp(4));
        locateButton = new ImageButton(host);
        locateButton.setImageResource(R.drawable.ico_my_location);
        locateButton.setContentDescription("回到我的位置");
        locateButton.setTooltipText("回到我的位置");
        locateButton.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        locateButton.setPadding(0, 0, 0, 0);
        locateButton.setBackground(TravelUi.fill(0x00ffffff, dp(24)));
        locateButton.setOnClickListener(v -> locate());
        locateControl = glassOverMap(locateButton, 24);
        locateControl.setVisibility(View.GONE);

        LinearLayout mapActions = new LinearLayout(host);
        mapActions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        mapActions.addView(glassOverMap(pinToggle, 26), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams locateAction = new LinearLayout.LayoutParams(dp(48), dp(48));
        locateAction.leftMargin = dp(8);
        mapActions.addView(locateControl, locateAction);
        LinearLayout.LayoutParams actions = new LinearLayout.LayoutParams(-1, -2);
        actions.bottomMargin = dp(10);
        dock.addView(mapActions, actions);
        // Next-stop trip bar (#45): collapsed it summarises the next stop
        // and its verifiable leg time with a manual navigation entry;
        // expanded it lists every stop and the edit entry. Hidden until a
        // draft trip reaches the map; navigation never starts by itself.
        LinearLayout tripBar = TravelUi.column(host);
        tripBar.setPadding(dp(16), dp(6), dp(10), dp(6));
        LinearLayout tripHead = new LinearLayout(host);
        tripHead.setGravity(Gravity.CENTER_VERTICAL);
        tripHead.setMinimumHeight(dp(52));
        tripSummary = TravelUi.text(host, "", 15, TravelUi.INK, true);
        tripSummary.setMaxLines(1);
        tripSummary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tripHead.addView(tripSummary, new LinearLayout.LayoutParams(0, -2, 1));
        Button tripNavigate = button("导航", v -> navigateNextStop());
        TravelUi.soften(host, tripNavigate, 0xe60a6e7e, TravelUi.WHITE, 18);
        tripNavigate.setTextSize(14);
        tripNavigate.setPadding(dp(16), dp(4), dp(16), dp(4));
        tripHead.addView(tripNavigate);
        tripChevron = new View(host);
        TravelUi.centerIcon(tripChevron, R.drawable.ico_chevron_down, TravelUi.SECONDARY);
        tripChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tripHead.addView(tripChevron, new LinearLayout.LayoutParams(dp(36), dp(48)));
        tripHead.setClickable(true);
        tripHead.setFocusable(true);
        tripHead.setOnClickListener(v -> {
            tripBarExpanded = !tripBarExpanded;
            renderTripBar();
        });
        tripBar.addView(tripHead);
        tripExpanded = TravelUi.column(host);
        tripDetails = new ScrollView(host);
        tripDetails.addView(tripExpanded, new ScrollView.LayoutParams(-1, -2));
        tripDetails.setVisibility(View.GONE);
        tripBar.addView(tripDetails, new LinearLayout.LayoutParams(-1, -2));
        tripBarWrap = glassOverMap(tripBar, 24);
        LinearLayout.LayoutParams tripBarParams = new LinearLayout.LayoutParams(-1, -2);
        tripBarParams.bottomMargin = dp(10);
        dock.addView(tripBarWrap, tripBarParams);
        pinPanel = TravelUi.column(host);
        pinPanel.setPadding(dp(18), dp(10), dp(18), dp(14));
        View handle = new View(host);
        handle.setBackground(TravelUi.fill(0x660a6e7e, dp(3)));
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(42), dp(5));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(12);
        pinPanel.addView(handle, handleParams);
        pinStatus = TravelUi.text(host, pinStatusState.text(), 13, TravelUi.SECONDARY, false);
        // A failed pin read stays visible and tapping it retries the
        // read in place (#245); a partial draw redraws in place
        // without touching saved data (#483). updatePinStatus arms
        // this only in those states.
        pinStatus.setOnClickListener(v -> {
            if (pinStatusState.drawRetryable()) renderMarkers();
            else if (pinStatusState.retryable()) refreshPins();
        });
        pinPanel.addView(pinStatus);
        importButton = button("导入标记 JSON", v -> choosePinFile());
        // A pre-rotation panel may still be importing (#427): this
        // successor starts disabled instead of admitting a second
        // import the first outcome would then wrongly release.
        importButton.setEnabled(!TravelPinStatus.importInFlight());
        TravelUi.soften(host, importButton, 0xe60a6e7e, TravelUi.WHITE, 18);
        importButton.setTextSize(15);
        LinearLayout.LayoutParams importParams = new LinearLayout.LayoutParams(-1, -2);
        importParams.topMargin = dp(10);
        importParams.bottomMargin = dp(6);
        pinPanel.addView(importButton, importParams);
        pinScroll = new ScrollView(host);
        pinRows = TravelUi.column(host);
        pinScroll.addView(pinRows);
        pinPanel.addView(pinScroll, new LinearLayout.LayoutParams(-1, dp(128)));
        pinSheet = glassOverMap(pinPanel, 28);
        LinearLayout.LayoutParams pinContainer = new LinearLayout.LayoutParams(-1, -2);
        pinContainer.bottomMargin = dp(10);
        dock.addView(pinSheet, pinContainer);
        togglePins(savedState != null && savedState.getBoolean(PIN_OPEN));
        renderTripBar();
        state = new Button(host);
        TravelUi.soften(host, state, 0x00ffffff, TravelUi.INK, 26);
        state.setTextSize(15);
        state.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        state.setPadding(dp(22), dp(6), dp(22), dp(6));
        stateWrap = glassOverMap(state, 26);
        LayoutParams center = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.CENTER);
        mapSurface.addView(stateWrap, center);
        if (!AmapGate.hasConfiguredKey(host)) {
            state("高德地图未配置", v -> details("高德地图未配置",
                "此测试包没有高德 Android SDK Key。需用绑定应用包名和签名的 Key 重新构建。"));
        } else if (!AmapGate.supportsMapAbi()) {
            state("此设备不支持原生地图", v -> details("暂不能显示高德地图",
                "当前地图 SDK 只随应用提供 ARM 原生库，请使用支持的安卓设备。"));
        } else if (AmapGate.hasConsent(host)) {
            startMap(savedState == null ? null : savedState.getBundle(MAP_STATE));
        } else {
            state("启用高德地图", v -> askConsent());
        }
        // Rotation dropped the editor window, not the draft: reopen it
        // with the same position and text, still unsubmitted (#337). A
        // submitted save is different (#440): its outcome is retained
        // for this panel, so consume that instead of reopening an
        // editor that could submit the same pin twice.
        if (pinDraftLat != null && pinSaving) {
            LatLng draftAt = new LatLng(pinDraftLat, pinDraftLng);
            post(() -> settleRestoredPinSave(draftAt));
        } else if (pinDraftLat != null) {
            LatLng draftAt = new LatLng(pinDraftLat, pinDraftLng);
            post(() -> { if (active()) addPin(draftAt); });
        }
    }

    /** Liquid Glass lens sampling the live map surface (gradient fallback below API 33). */
    public View glassOverMap(View content, int radius) {
        return TravelUi.glassWrap(host, mapSurface, content, radius);
    }

    public void setChrome(View controls, View navigation) {
        header = controls;
        LayoutParams top = new LayoutParams(-1, -2, Gravity.TOP);
        top.setMargins(dp(16), dp(12), dp(16), 0);
        addView(controls, top);
        navigation.setBackground(null);
        dock.addView(glassOverMap(navigation, 29), new LinearLayout.LayoutParams(-1, -2));

    }

    private void positionChrome() {
        int topSpace = header == null || headerHiddenForPanels
            ? 0 : header.getBottom();
        int bottomSpace = dock.getHeight() + dp(9);
        stateWrap.setTranslationY((topSpace - bottomSpace) / 2f);
        if (mapView != null) mapView.getMap().getUiSettings().setLogoBottomMargin(bottomSpace + dp(7));
    }

    private void askConsent() {
        showDialog(new AlertDialog.Builder(host)
            .setTitle("高德地图")
            .setMessage("本页使用高德地图 SDK 联网加载地图。只有你点击「回到我的位置」并授权时，才会读取一次当前位置。请查看高德隐私政策后决定是否启用。")
            .setNeutralButton("隐私政策", (d, w) -> {
                try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AmapGate.PRIVACY_URL))); }
                catch (ActivityNotFoundException e) {
                    Toast.makeText(host, "没有可打开政策的浏览器", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("暂不启用", null)
            .setPositiveButton("同意并启用", (d, w) -> {
                AmapGate.grantConsent(host);
                startMap(null);
                queryPendingRoads(trip);
            }));
    }

    private void startMap(Bundle restoredState) {
        if (destroyed || mapView != null || !AmapGate.hasConfiguredKey(host)
                || !AmapGate.supportsMapAbi() || !AmapGate.hasConsent(host)) return;
        ready = false;
        locateControl.setVisibility(View.GONE);
        state("地图加载中", v -> details("正在加载", "地图绘制需要网络。"));
        TextureMapView candidate = null;
        try {
            AmapGate.initMapPrivacy(host.getApplicationContext());
            candidate = new TextureMapView(host);
            candidate.onCreate(restoredState);
            TextureMapView current = candidate;
            mapView = candidate;
            var map = candidate.getMap();
            map.getUiSettings().setZoomControlsEnabled(false);
            map.getUiSettings().setMyLocationButtonEnabled(false);
            positionChrome();
            if (restoredState == null) {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(30.2505, 120.1505), 12f));
            }
            map.setOnMapLongClickListener(point -> host.runOnUiThread(() -> {
                if (active() && ready && mapView == current) addPin(point);
            }));
            // Finger drag/pinch on the map itself claims the camera,
            // like 我的位置 and pin focus already did: a late road
            // result for the same draft must not re-frame the trip
            // over the area the user dragged to (#244). Plain taps
            // and long-press pin drops do not claim it.
            map.setOnMapTouchListener(event -> {
                if (mapView == current)
                    tripCamera.touchAction(event.getActionMasked());
            });
            map.setAMapGestureListener(new com.amap.api.maps.model.AMapGestureListener() {
                @Override public void onDoubleTap(float x, float y) {
                    // Double-tap zooms: same camera claim as a drag.
                    if (mapView == current) tripCamera.doubleTapZoom();
                }
                @Override public void onSingleTap(float x, float y) { }
                @Override public void onFling(float velocityX, float velocityY) { }
                @Override public void onScroll(float distanceX, float distanceY) { }
                @Override public void onLongPress(float x, float y) { }
                @Override public void onDown(float x, float y) { }
                @Override public void onUp(float x, float y) { }
                @Override public void onMapStable() { }
            });
            map.setOnMapLoadedListener(() -> host.runOnUiThread(() -> {
                if (!destroyed && mapView == current) {
                    ready = true;
                    locateControl.setVisibility(View.VISIBLE);
                    removeCallbacks(loadTimeout);
                    stateWrap.setVisibility(View.GONE);
                    // Base-map readiness only picks the hint a
                    // successful pin load shows; it must not replace
                    // a pin-read failure with the normal hint (#245).
                    pinStatusState.mapReady();
                    updatePinStatus();
                    renderMarkers();
                    drawTrip();
                    startLocationIfReady();
                }
            }));
            mapSurface.addView(candidate, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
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
            TextureMapView old = mapView;
            mapView = null;
            release(old);
            startMap(null);
        });
    }

    public void resumeMap() {
        resumed = true;
        currentPanel = new java.lang.ref.WeakReference<>(this);
        // A new plan/selection clear()ed the retained trip while this
        // panel was away: drop the old draft's numbered markers and lines
        // instead of presenting them as the current draft (#199). Only the
        // trip overlays go; saved pins and the location dot stay. A plain
        // tab switch does not clear, so the current trip is kept, and a
        // fresh draft is delivered (and retained) before resumeMap() runs.
        if (com.example.travelguide.itinerary.TripMapPreview.superseded(trip)) {
            trip = null;
            tripPending = false;
            removeTripOverlays();
            // The next-stop bar belongs to the same superseded draft:
            // leaving it up showed the old place with a navigation
            // button that no-ops on trip == null (#326). Re-rendering
            // with no current trip hides it; collapse it so the next
            // draft starts closed.
            tripBarExpanded = false;
            renderTripBar();
        }
        refreshPins();
        importButton.setEnabled(!TravelPinStatus.importInFlight());
        // An import that finished on the pre-rotation panel left its
        // outcome here; show it and refresh once, without re-importing
        // or making the user leave and return (#350).
        consumeImportOutcome();
        consumePinSaveOutcome();
        // A recreated panel picks up the retained edited trip; its changed
        // legs still need their fresh roads queried (#123).
        queryPendingRoads(trip);
        if (mapView == null) {
            // Consent may have been granted on another page while this
            // panel already existed (#268): start now instead of asking
            // again. startMap re-checks key/ABI/consent, so a panel the
            // user never consented on stays on the enable prompt.
            if (AmapGate.hasConsent(host)) startMap(null);
            return;
        }
        mapView.onResume();
        drawTrip();
        startLocationIfReady();
        if (!ready) {
            removeCallbacks(loadTimeout);
            postDelayed(loadTimeout, LOAD_WAIT_MS);
        }
    }

    public void pauseMap() {
        resumed = false;
        // Cancelling the locator must not silently drop a fix the user
        // asked for: it becomes pending and resumes on return, in this
        // panel or the recreated one after rotation (#343).
        pendingLocate.interrupted();
        locator.cancel();
        locateButton.setEnabled(true);
        removeCallbacks(loadTimeout);
        if (mapView != null) mapView.onPause();
    }

    /**
     * Identity of the route a camera lock belongs to (#837): stop
     * ids and coordinates in order. Renaming a stop or completing
     * its roads keeps the key; swapping, moving or reordering a
     * stop changes it. Null when no trip is shown.
     */
    private static String routeKey(
            com.example.travelguide.itinerary.TripMapPreview trip) {
        if (trip == null || trip.route() == null) return null;
        StringBuilder key = new StringBuilder();
        for (var stop : trip.route().stops()) {
            if (key.length() > 0) key.append('\u001f');
            key.append(stop.id).append('@')
                .append(stop.latitude).append(',').append(stop.longitude);
        }
        return key.length() == 0 ? null : key.toString();
    }

    public void saveMap(Bundle state) {
        state.putBoolean(PIN_OPEN, !pinPanelIsClosed());
        if (pinDraftLat != null) {
            state.putDouble(PIN_DRAFT_LAT, pinDraftLat);
            state.putDouble(PIN_DRAFT_LNG, pinDraftLng);
            state.putString(PIN_DRAFT_NAME, pinDraftName);
            state.putString(PIN_DRAFT_NOTE, pinDraftNote);
            state.putBoolean(PIN_SAVING, pinSaving);
            state.putLong(PIN_SAVE_ID, pinSaveId);
        }
        state.putBoolean(TRIP_CAMERA_USER_MOVED, tripCamera.userMoved());
        state.putString(TRIP_CAMERA_ROUTE, routeKey(trip));
        state.putBoolean(TRIP_BAR_EXPANDED, tripBarExpanded);
        // Save the shown draft for process-death restore (#863),
        // but never a superseded one: a new selection/plan cleared
        // the retained trip while this panel was away, and saving
        // its route would resurrect a draft the user replaced. The
        // retained trip must still be this same route content.
        var retainedTrip =
            com.example.travelguide.itinerary.TripMapPreview.retained();
        if (trip != null && trip.route() != null
                && !com.example.travelguide.itinerary.TripMapPreview
                    .superseded(trip)
                && retainedTrip != null && retainedTrip.route() != null
                && retainedTrip.route().toJson()
                    .equals(trip.route().toJson())) {
            state.putString(TRIP_ROUTE, trip.route().toJson());
            state.putString(TRIP_REVISION, trip.draftRevision());
        }
        boolean locating = pendingLocate.savedPending();
        state.putBoolean(LOCATE_PENDING, locating);
        state.putBoolean(MOVED_SINCE_LOCATE, locating && tripCamera.movedSinceLocate());
        if (mapView == null) return;
        Bundle saved = new Bundle();
        mapView.onSaveInstanceState(saved);
        state.putBundle(MAP_STATE, saved);
    }

    public void lowMemoryMap() {
        if (mapView != null) mapView.onLowMemory();
    }

    public void destroyMap() {
        destroyed = true;
        if (currentPanel != null && currentPanel.get() == this) currentPanel = null;
        locator.cancel();
        dismissDialog();
        pinIo.execute(pinStore::close);
        removeCallbacks(loadTimeout);
        TextureMapView old = mapView;
        mapView = null;
        release(old);
    }

    private void release(TextureMapView view) {
        if (view == null) return;
        pendingLocate.interrupted();
        locator.cancel();
        locationMarker.forget();
        markers.clear();
        tripMarkers.clear();
        tripLines.clear();
        tripPending = trip != null;
        mapSurface.removeView(view);
        try { view.onDestroy(); }
        catch (RuntimeException | LinkageError ignored) { /* A failed map initialization may not have a renderer. */ }
    }

    private void locate() {
        if (!active() || !resumed || !ready) return;
        if (!locator.allowed()) {
            host.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATE_PERMISSION);
            return;
        }
        tripCamera.locateRequested();
        pendingLocate.request();
        startLocationIfReady();
    }

    public void onLocationPermissionResult(int code, int[] results) {
        if (code != LOCATE_PERMISSION || results.length == 0 || !active()) return;
        if (!locator.allowed()) {
            // Explicit failure: the old dot must not pose as a current fix (#156).
            locationMarker.clear();
            locationNotice("未开启定位，仍可正常浏览地图。");
            return;
        }
        tripCamera.locateRequested();
        pendingLocate.request();
        startLocationIfReady();
    }

    private void startLocationIfReady() {
        if (!active() || !resumed || mapView == null) return;
        if (!pendingLocate.tryStart(ready)) return;
        TextureMapView target = mapView;
        locateButton.setEnabled(false);
        locator.request(new HomeLocation.Callback() {
            @Override public void found(Location location, boolean precise) {
                pendingLocate.finished();
                locateButton.setEnabled(true);
                if (!active() || !resumed || mapView != target) return;
                try {
                    LatLng gps = new LatLng(location.getLatitude(), location.getLongitude());
                    LatLng center = new CoordinateConverter(host.getApplicationContext())
                        .from(CoordinateConverter.CoordType.GPS).coord(gps).convert();
                    if (center == null) throw new IllegalStateException("No map coordinate");
                    var map = target.getMap();
                    String label = precise ? "我的位置" : "我的大致位置";
                    Marker next = map.addMarker(new MarkerOptions().position(center).title(label)
                        .anchor(.5f, .5f).zIndex(120).icon(BitmapDescriptorFactory.fromBitmap(locationDot())));
                    if (next == null) throw new IllegalStateException("No location marker");
                    locationMarker.replace(next);
                    // The dot always updates, but the camera only
                    // follows when the user has not re-framed since
                    // asking (#699): a drag while the fix was
                    // pending keeps the place they dragged to.
                    // Tapping the crosshair again re-requests it.
                    if (!tripCamera.movedSinceLocate()) {
                        map.animateCamera(CameraUpdateFactory.newLatLngZoom(center, precise ? 16f : 13f));
                        // The user's own fix owns the camera now: a
                        // late same-draft road result must not pull
                        // it back to the trip when it redraws (#198).
                        tripCamera.userMovedCamera();
                    }
                    announceForAccessibility(label + "已显示在地图上");
                } catch (RuntimeException | LinkageError error) {
                    // The new fix could not be shown; drop any dot rather than
                    // leave a stale (or half-shown) one labelled as current (#156).
                    locationMarker.clear();
                    locationNotice("暂时无法在地图上显示位置。");
                }
            }

            @Override public void unavailable(String message) {
                pendingLocate.finished();
                locateButton.setEnabled(true);
                if (mapView != target) return;
                // Explicit failure: remove the previous dot so it cannot pose
                // as this attempt's result; other markers are untouched (#156).
                locationMarker.clear();
                if (active() && resumed) locationNotice(message);
            }
        });
    }

    private Bitmap locationDot() {
        int size = dp(20);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float center = size / 2f;
        paint.setColor(0x550078ff);
        canvas.drawCircle(center, center, center, paint);
        paint.setColor(0xffffffff);
        canvas.drawCircle(center, center, size * .38f, paint);
        paint.setColor(0xff0078ff);
        canvas.drawCircle(center, center, size * .29f, paint);
        return bitmap;
    }

    private void locationNotice(String message) {
        Toast.makeText(host, message, Toast.LENGTH_SHORT).show();
    }

    private Button button(String label, OnClickListener action) {
        Button b = new Button(host);
        b.setText(label);
        b.setOnClickListener(action);
        glassButton(b, 18, TravelUi.BLUE);
        b.setTextSize(15);
        return b;
    }

    private int dp(int value) { return TravelUi.dp(host, value); }

    private boolean active() { return !destroyed && !host.isFinishing() && !host.isDestroyed(); }

    private boolean pinPanelIsClosed() { return pinSheet.getVisibility() != View.VISIBLE; }

    private void togglePins(boolean open) {
        pinSheet.setVisibility(open ? View.VISIBLE : View.GONE);
        updateToggle();

    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        adjustCompactChrome(widthSpec, heightSpec);
        super.onMeasure(widthSpec, heightSpec);
    }

    /**
     * #830 also applies to expanded trip details. First measure the dock at its
     * natural height so Android has not yet clipped the navigation or action rows.
     * Then cap only the two scroll viewports before FrameLayout's real measure.
     * No posted reflow and no requestLayout from measured (already capped) heights.
     */
    private void adjustCompactChrome(int widthSpec, int heightSpec) {
        boolean pinsOpen = !pinPanelIsClosed();
        boolean tripOpen = tripBarWrap.getVisibility() == View.VISIBLE
            && tripDetails.getVisibility() == View.VISIBLE;
        setMeasuredHeight(pinScroll, dp(128));
        setMeasuredHeight(tripDetails, LayoutParams.WRAP_CONTENT);
        headerHiddenForPanels = false;
        if ((!pinsOpen && !tripOpen) || MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED)
            return;

        LayoutParams dockSpace = (LayoutParams) dock.getLayoutParams();
        int dockWidth = getChildMeasureSpec(widthSpec,
            getPaddingLeft() + getPaddingRight() + dockSpace.leftMargin + dockSpace.rightMargin,
            dockSpace.width);
        dock.measure(dockWidth, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int pinHeight = pinsOpen ? pinScroll.getMeasuredHeight() : 0;
        int tripHeight = tripOpen ? tripDetails.getMeasuredHeight() : 0;
        int fixedDock = dock.getMeasuredHeight() - pinHeight - tripHeight;
        int height = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom()
            - dockSpace.topMargin - dockSpace.bottomMargin;

        int headerBottom = 0;
        if (header != null) {
            // INVISIBLE rather than GONE: its natural bottom is still measurable
            // after a resize or font change even when it cannot currently be tapped.
            measureChildWithMargins(header, widthSpec, 0, heightSpec, 0);
            headerBottom = header.getMeasuredHeight() + ((LayoutParams) header.getLayoutParams()).topMargin;
        }
        MapChromeBudget fit = MapChromeBudget.fit(height, fixedDock, headerBottom,
            dp(8), tripHeight, pinHeight, dp(48));
        headerHiddenForPanels = fit.hideHeader;
        if (pinsOpen && fit.pinHeight < pinHeight) setMeasuredHeight(pinScroll, fit.pinHeight);
        if (tripOpen && fit.tripHeight < tripHeight) setMeasuredHeight(tripDetails, fit.tripHeight);
    }

    private void setMeasuredHeight(View view, int height) {
        if (view.getLayoutParams().height == height) return;
        view.getLayoutParams().height = height;
        // Invalidate cached measures only up to the dock, not a new layout pass.
        for (View child = view; child != null; ) {
            child.forceLayout();
            if (child == dock || !(child.getParent() instanceof View)) break;
            child = (View) child.getParent();
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (header != null) header.setVisibility(headerHiddenForPanels ? View.INVISIBLE : View.VISIBLE);
        positionChrome();
    }

    private void updateToggle() {
        pinToggle.setText((pinPanelIsClosed() ? "展开标记点" : "收起标记点") + "（" + pins.size() + "）");
    }

    private void updatePinStatus() {
        pinStatus.setText(pinStatusState.text());
        boolean retryable = pinStatusState.retryable();
        pinStatus.setClickable(retryable);
        pinStatus.setFocusable(retryable);
    }

    private void refreshPins() {
        if (!active()) return;
        pinStatusState.loadStarted();
        updatePinStatus();
        pinIo.execute(() -> {
            try {
                List<Place> stored = pinStore.list();
                host.runOnUiThread(() -> { if (active()) showPins(stored); });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (!active()) return;
                    pinStatusState.loadFailed();
                    updatePinStatus();
                });
            }
        });
    }

    private void showPins(List<Place> stored) {
        pins = stored;
        pinStatusState.loadSucceeded();
        updateToggle();
        updatePinStatus();
        pinRows.removeAllViews();
        if (pins.isEmpty()) {
            TextView empty = TravelUi.text(host, "本机还没有标记点。", 13, TravelUi.SECONDARY, false);
            empty.setPadding(dp(4), dp(10), dp(4), dp(10));
            pinRows.addView(empty);
        }
        // Same-name markers must be tellable apart before the tap
        // jumps to one of them (#663): duplicate names carry their
        // note/address, else coordinates; unique names stay plain.
        // The tap still focuses the row's own place.
        List<PinLabels.Row> pinRowsForLabels = new ArrayList<>();
        for (Place place : pins) {
            pinRowsForLabels.add(new PinLabels.Row(place.name,
                place.description, place.address, place.latitude,
                place.longitude, place.demo));
        }
        List<String> pinLabels = PinLabels.drawer(pinRowsForLabels);
        for (int i = 0; i < pins.size(); i++) {
            Place place = pins.get(i);
            Button row = button(pinLabels.get(i), v -> focusPin(place));
            glassButton(row, 16, TravelUi.INK);
            row.setTextSize(15);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(4), dp(16), dp(4));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.topMargin = dp(6);
            pinRows.addView(row, rowParams);
        }
        renderMarkers();
    }

    public void showTrip(com.example.travelguide.itinerary.TripMapPreview next) {
        // A genuinely new draft starts folded; the same draft keeps
        // the user's state. Sameness is the draft revision, not the
        // route instance: reordering stops inside one draft yields a
        // new route object under the same revision and must not fold
        // the bar (#469), and a late road result / recreation
        // redelivery of the same route likewise keeps it. A preview
        // with no revision is the same draft only when it is the
        // very same route instance.
        boolean sameDraft = trip != null && next != null
            && (trip.route() == next.route()
                || (trip.draftRevision() != null
                    && trip.draftRevision().equals(next.draftRevision())));
        if (!sameDraft && (trip != null || next != null)
                && !(trip == null && next == null))
            tripBarExpanded = false;
        trip = next;
        tripPending = true;
        // Same route = same draft (e.g. a late road result): keep any
        // camera the user positioned. A new route frames itself.
        tripCamera.tripShown(next == null ? null : next.route());
        com.example.travelguide.itinerary.TripMapPreview.retain(next);
        renderTripBar();
        queryPendingRoads(next);
        if (resumed) drawTrip();
    }

    /** Renders the next-stop bar from the current draft, if any (#45). */
    private void renderTripBar() {
        NextStopBar bar = nextStopBar();
        tripBarWrap.setVisibility(bar.visible ? View.VISIBLE : View.GONE);
        if (!bar.visible) return;
        // A draft restored after process death brings its stops
        // back without road geometry (#726): say so on the bar
        // itself, not only once expanded, and never draw a
        // substitute line.
        boolean roadsMissing = trip != null && trip.stopsOnly();
        tripSummary.setText(bar.summary + (roadsMissing ? " · 道路未恢复" : ""));
        tripChevron.setRotation(tripBarExpanded ? 180f : 0f);
        tripExpanded.removeAllViews();
        tripDetails.setVisibility(tripBarExpanded ? View.VISIBLE : View.GONE);
        if (!tripBarExpanded) return;
        if (roadsMissing) {
            TextView notice = TravelUi.text(host,
                "道路未恢复：仅显示已确认站点，未重新查询路线。",
                13, TravelUi.SECONDARY, false);
            notice.setPadding(dp(2), dp(5), dp(6), dp(5));
            tripExpanded.addView(notice);
        }
        for (String row : bar.expandedRows()) {
            TextView stop = TravelUi.text(host, row, 14, TravelUi.INK, false);
            stop.setPadding(dp(2), dp(5), dp(6), dp(5));
            stop.setLineSpacing(0, 1.2f);
            tripExpanded.addView(stop);
        }
        // Reuse the conversation that produced this draft, like the
        // bottom tab does; a bare launch opens a blank chat (#270).
        // The shown draft rides along (#849): if that conversation
        // was exited meanwhile, reuse finds nothing and a fresh chat
        // would open blank while this map still shows the draft --
        // the route and revision let the new chat adopt exactly
        // what is drawn here. A live chat holding the same draft
        // ignores the extras and keeps its conversation.
        Button edit = button("回对话修改行程", v -> {
            Intent intent = new Intent(host, ItineraryActivity.class).addFlags(
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (trip != null && trip.route() != null) {
                intent.putExtra(ItineraryActivity.MAP_DRAFT_ROUTE,
                    trip.route().toJson());
                intent.putExtra(ItineraryActivity.MAP_DRAFT_REVISION,
                    trip.draftRevision());
            }
            host.startActivity(intent);
        });
        TravelUi.soften(host, edit, 0x8cd9ecec, TravelUi.BLUE, 16);
        edit.setTextSize(14);
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(-1, -2);
        editParams.topMargin = dp(8);
        editParams.bottomMargin = dp(6);
        tripExpanded.addView(edit, editParams);
    }

    private NextStopBar nextStopBar() {
        if (trip == null || trip.route() == null) return NextStopBar.of(null, null);
        List<String> names = new ArrayList<>();
        for (var stop : trip.route().stops()) names.add(stop.name);
        List<NextStopBar.Leg> legs = new ArrayList<>();
        for (var leg : trip.legs())
            legs.add(new NextStopBar.Leg(leg.walking(), leg.roadSeconds()));
        return NextStopBar.of(names, legs);
    }

    /** Manual navigation entry: mode choice first, never auto-started. */
    private void navigateNextStop() {
        NextStopBar bar = nextStopBar();
        if (!bar.visible || trip == null || trip.route() == null) return;
        var stop = trip.route().stops().get(bar.nextIndex);
        AmapRouteHandoff.Mode[] modes = AmapRouteHandoff.Mode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = modes[i].label;
        showDialog(new AlertDialog.Builder(host).setTitle("用高德规划到" + stop.name)
            .setItems(labels, (dialog, picked) -> openDirections(stop, modes[picked]))
            .setNegativeButton("取消", null));
    }

    private void openDirections(com.example.travelguide.itinerary.ItineraryRoute.Stop stop,
                                AmapRouteHandoff.Mode mode) {
        AmapRouteHandoff.Links links =
            AmapRouteHandoff.links(stop.longitude, stop.latitude, stop.name, mode);
        if (links == null || openAmapLink(links.nativeUri, AmapRouteHandoff.AMAP_PACKAGE)) return;
        showDialog(new AlertDialog.Builder(host).setTitle("无法打开高德地图 App")
            .setMessage("可以用网页版高德规划到这站的路线。")
            .setNegativeButton("取消", null)
            .setPositiveButton("打开网页版", (dialog, which) -> {
                if (!openAmapLink(links.webUri, null))
                    toast("请安装能打开网页的浏览器，或直接安装高德地图。");
            }));
    }

    private boolean openAmapLink(String link, String targetPackage) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        if (targetPackage != null)
            intent.setPackage(targetPackage).addCategory(Intent.CATEGORY_DEFAULT);
        try {
            host.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    /**
     * Legs an edit changed arrive without their old-direction line; query the
     * new direction once per edit and redraw when it lands. Without a
     * configured key or consent nothing is sent and the legs stay pending,
     * so granting consent later can still start the query.
     */
    private void queryPendingRoads(com.example.travelguide.itinerary.TripMapPreview preview) {
        if (preview == null || preview.route() == null || preview.pendingRoads().isEmpty()) return;
        if (!AmapGate.hasConfiguredKey(host) || !AmapGate.hasConsent(host)) return;
        for (var leg : preview.pendingRoads()) {
            // TripRoadQuery claims each leg against the retained draft,
            // so this panel — or one recreated by rotation — never sends
            // a second query for a leg already in flight (#161). The
            // merged result comes back through the TripMapPreview
            // foreground listener (or pending on resume), never through a
            // second direct callback into this panel (#147).
            com.example.travelguide.itinerary.TripRoadQuery.query(host, preview, leg);
        }
    }

    private void drawTrip() {
        if (!resumed || !ready || mapView == null) return;
        if (trip == null) {
            // No current draft is not proof the old draft's overlays
            // are gone (#777): resumeMap() drops a superseded trip
            // and clears its numbered markers once, and when that
            // cleanup fails once the failed overlays stay tracked
            // (#719/#763) with no next draft to trigger a redraw.
            // Retry removing exactly those stale trip overlays on
            // the existing bounded triggers (resume, map-ready,
            // size); saved pins and the location dot stay, and no
            // planning query is re-sent.
            if (!tripMarkers.isEmpty() || !tripLines.isEmpty())
                removeTripOverlays();
            return;
        }
        if (!tripPending) return;
        if (getWidth() <= dp(180) || getHeight() <= dp(180)) return;
        tripPending = false;
        var route = trip;
        try {
            // Clearing the previous draft's overlays is part of the
            // draw (#719): one remove() throwing here used to escape
            // the callback with tripPending already cleared, so the
            // retained draft never redrew. A failed cleanup aborts
            // before anything new is added and takes the same
            // bounded-retry path as a failed draw below; saved pins
            // and the location marker are never touched, and no
            // planning query is re-sent.
            if (!removeTripOverlays())
                throw new IllegalStateException("Old trip overlays not removed");
            var map = mapView.getMap();
            var bounds = com.amap.api.maps.model.LatLngBounds.builder();
            int number = 0;
            for (var stop : route.route().stops()) {
                var p = new LatLng(stop.latitude, stop.longitude);
                bounds.include(p);
                Marker marker = map.addMarker(new MarkerOptions().position(p).title(stop.name)
                    .anchor(0.5f,1f).icon(BitmapDescriptorFactory.fromBitmap(
                        GlassDetails.glassPin(host,Integer.toString(++number),false))));
                if (marker == null) throw new IllegalStateException("No stop marker");
                tripMarkers.add(marker);
            }
            for (var line : route.lines()) {
                var points = new java.util.ArrayList<LatLng>(line.points().size());
                for (var p : line.points()) {
                    var coordinate = new LatLng(p.latitude(),p.longitude());
                    bounds.include(coordinate);
                    points.add(coordinate);
                }
                var overlay = map.addPolyline(new com.amap.api.maps.model.PolylineOptions().addAll(points)
                    .width(dp(5)).color(line.walking() ? TravelUi.WALK_LINE : TravelUi.BLUE));
                if (overlay == null) throw new IllegalStateException("No route overlay");
                tripLines.add(overlay);
            }
            if (tripCamera.frameTripOnDraw()) {
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(),dp(90)));
            }
        } catch (RuntimeException | LinkageError error) {
            removeTripOverlays();
            // One failed draw is not a completed draw (#230): the
            // retained draft stays pending so the next resume/size/
            // show trigger retries it once the SDK recovers. Retry is
            // bounded by those existing triggers, never a loop. Any
            // overlay whose removal also failed stays tracked above
            // for that retry instead of being orphaned (#719).
            tripPending = trip != null;
            Toast.makeText(host,"路线暂时未能画在地图上，行程仍可在会话查看。",Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh) {
        super.onSizeChanged(w,h,oldw,oldh);

        if (w > 0 && h > 0 && (tripPending || (trip == null
                && (!tripMarkers.isEmpty() || !tripLines.isEmpty()))))
            post(this::drawTrip);
    }

    /**
     * Remove only this draft's numbered markers and road lines.
     * One overlay's remove() throwing (#719) neither escapes into
     * the UI callback nor orphans that overlay: it stays tracked so
     * the next bounded redraw retries removing it, while the rest
     * are still cleared. False when anything could not be removed.
     * A marker remove() returning normally is not proof either
     * (#763): the SDK can swallow the layer error and leave the
     * marker on the map, so the reference is dropped only once
     * isRemoved() confirms the removal; otherwise the marker stays
     * tracked and cleanup reports failure, taking the same bounded
     * redraw retry instead of drawing new numbers over the old.
     * Saved pins and the location marker are never touched here.
     */
    private boolean removeTripOverlays() {
        boolean removed = true;
        for (var markers = tripMarkers.iterator(); markers.hasNext(); ) {
            try {
                Marker marker = markers.next();
                marker.remove();
                if (marker.isRemoved()) markers.remove();
                else removed = false;
            } catch (RuntimeException | LinkageError error) {
                removed = false;
            }
        }
        for (var lines = tripLines.iterator(); lines.hasNext(); ) {
            try {
                lines.next().remove();
                lines.remove();
            } catch (RuntimeException | LinkageError error) {
                removed = false;
            }
        }
        return removed;
    }

    private void renderMarkers() {
        if (!ready || mapView == null) return;
        int expected = 0;
        for (Place place : pins) if (place.hasCoordinates()) expected++;
        int drawn = 0;
        try {
            AMap map = mapView.getMap();
            for (Marker marker : markers.values()) marker.remove();
            markers.clear();
            for (Place place : pins) {
                if (!place.hasCoordinates()) continue;
                String subtitle = place.description.isEmpty() ? place.address : place.description;
                if (place.demo) subtitle = "本地示例 · " + subtitle;
                // Glass pin drawn in code; title/snippet and tap semantics unchanged.
                Marker marker = map.addMarker(new MarkerOptions().position(coordinates(place))
                        .title(place.name).snippet(subtitle).anchor(0.5f, 1f)
                        .icon(BitmapDescriptorFactory.fromBitmap(
                            GlassDetails.glassPin(host, null, place.id.equals(selectedPinId)))));
                if (marker != null) {
                    markers.put(place.id, marker);
                    drawn++;
                }
            }
        } catch (RuntimeException | LinkageError error) {
            // Markers already drawn stay; the shortfall is reported
            // below like a null marker, not hidden behind the hint.
        }
        // A pin the SDK did not draw (null marker or a failed draw)
        // must not silently vanish while the list still shows it
        // (#483): the status line counts the undrawn pins and offers
        // a redraw; a complete draw restores the normal hint.
        pinStatusState.markersDrawn(drawn, expected);
        updatePinStatus();
    }

    private static LatLng coordinates(Place place) {
        return new LatLng(place.latitude, place.longitude);
    }

    /** Selected pin gets the deeper glass + gold ring; the previous one resets. */
    private void selectPin(String id) {
        String previous = selectedPinId;
        selectedPinId = id;
        if (previous != null && !previous.equals(id)) {
            Marker old = markers.get(previous);
            if (old != null) old.setIcon(BitmapDescriptorFactory.fromBitmap(
                GlassDetails.glassPin(host, null, false)));
        }
        Marker current = markers.get(id);
        if (current != null) current.setIcon(BitmapDescriptorFactory.fromBitmap(
            GlassDetails.glassPin(host, null, true)));
    }

    private void focusPin(Place place) {
        // Record the selection even when this pin's marker has not
        // drawn yet (#794): the camera and detail already move to
        // it, so a later redraw must highlight this pin, not the
        // previously selected one. selectPin resets the old marker
        // and tolerates the missing new one; renderMarkers applies
        // the selected icon when the marker finally draws.
        if (place.hasCoordinates()) selectPin(place.id);
        if (ready && mapView != null && place.hasCoordinates()) {
            try {
                mapView.getMap().animateCamera(CameraUpdateFactory.newLatLngZoom(coordinates(place), 16f));
                tripCamera.userMovedCamera();
                Marker marker = markers.get(place.id);
                if (marker != null) {
                    marker.showInfoWindow();
                    return;
                }
            } catch (RuntimeException | LinkageError ignored) { /* Offline detail is still available. */ }
        }
        String content = place.description.isEmpty() ? place.address : place.description;
        if (content.isEmpty()) content = "未提供备注。";
        if (place.hasCoordinates()) content += "\n\n坐标（GCJ-02）："
                + place.latitude + ", " + place.longitude;
        AlertDialog.Builder dialog = new AlertDialog.Builder(host)
                .setTitle(place.name).setMessage(content).setPositiveButton("关闭", null);
        if (place.hasCoordinates()) dialog.setNeutralButton("用高德地图打开", (d, w) -> openPinExternally(place));
        dialog.show();
    }

    private void openPinExternally(Place place) {
        Uri uri = Uri.parse("https://uri.amap.com/marker").buildUpon()
                .appendQueryParameter("position", place.longitude + "," + place.latitude)
                .appendQueryParameter("name", place.name).appendQueryParameter("coordinate", "gaode")
                .appendQueryParameter("callnative", "1").build();
        try { host.startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
        catch (ActivityNotFoundException error) { toast("没有可打开高德地图的应用"); }
    }

    private void clearPinDraft() {
        pinDraftLat = null;
        pinDraftLng = null;
        pinDraftName = "";
        pinDraftNote = "";
    }

    private void addPin(LatLng position) {
        // One submitted save at a time (#570): starting a second
        // pin while the previous write is in flight let that
        // write's late outcome clear this draft. Block explicitly
        // instead of silently losing either pin; the draft fields
        // are untouched, so an unsubmitted draft survives to retry.
        if (TravelPinStatus.anyPinSaveRunning()) {
            toast("上一标记正在保存，请稍候再添加。");
            return;
        }
        addPinEditor(position);
    }

    private void addPinEditor(LatLng position) {
        boolean restored = pinDraftLat != null
            && pinDraftLat == position.latitude && pinDraftLng == position.longitude;
        pinDraftLat = position.latitude;
        pinDraftLng = position.longitude;
        if (!restored) { pinDraftName = ""; pinDraftNote = ""; }
        LinearLayout form = TravelUi.column(host);
        form.setPadding(dp(18), dp(6), dp(18), 0);
        EditText name = new EditText(host);
        styleInput(name);
        name.setHint("名称（必填）");
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MapPinCodec.MAX_NAME)});
        name.setText(pinDraftName);
        name.setSelection(name.getText().length());
        name.addTextChangedListener(new TextWatcher() {
            @Override public void afterTextChanged(Editable text) {
                pinDraftName = text.toString();
            }
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) { }
        });
        form.addView(name);
        EditText note = new EditText(host);
        styleInput(note);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2);
        noteParams.topMargin = dp(10);
        note.setLayoutParams(noteParams);
        note.setHint("备注（选填）");
        note.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        note.setMaxLines(4);
        note.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MapPinCodec.MAX_NOTE)});
        note.setText(pinDraftNote);
        note.setSelection(note.getText().length());
        note.addTextChangedListener(new TextWatcher() {
            @Override public void afterTextChanged(Editable text) {
                pinDraftNote = text.toString();
            }
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) { }
        });
        form.addView(note);
        AlertDialog editor = new AlertDialog.Builder(host).setTitle("添加标记点").setView(form)
                .setNegativeButton("取消", (d, w) -> clearPinDraft())
                .setPositiveButton("保存", null).create();
        // Back/outside dismissal is a cancel too: the draft goes with
        // it, never resurrecting after a later rotation.
        editor.setOnCancelListener(d -> clearPinDraft());
        editor.setOnShowListener(d -> {
            Button save = editor.getButton(AlertDialog.BUTTON_POSITIVE);
            Button cancel = editor.getButton(AlertDialog.BUTTON_NEGATIVE);
            save.setOnClickListener(v -> {
                Place point;
                try {
                    point = MapPinCodec.point(name.getText().toString(), note.getText().toString(),
                            position.latitude, position.longitude);
                } catch (IllegalArgumentException error) {
                    name.setError(error.getMessage());
                    return;
                }
                // The queued write cannot be recalled once submitted,
                // so stop offering 取消 as if it could abandon it:
                // disable both buttons and back/outside dismissal, and
                // say the save is in flight (#338).
                save.setEnabled(false);
                save.setText("正在保存…");
                cancel.setEnabled(false);
                // Freeze the inputs too (#605): edits made while the
                // queued write runs cannot join it, and letting the
                // form change only to close on the old content's
                // success silently dropped them.
                name.setEnabled(false);
                note.setEnabled(false);
                editor.setCancelable(false);
                // Submitted, not abandoned (#440): the form stays in
                // the draft fields, marked saving, so rotation carries
                // it across; the retained outcome then decides whether
                // the successor clears it (written) or reopens it
                // (failed). Clearing it here lost name, note and the
                // failure notice together.
                pinDraftLat = position.latitude;
                pinDraftLng = position.longitude;
                pinDraftName = name.getText().toString();
                pinDraftNote = note.getText().toString();
                pinSaving = true;
                pinSaveId = TravelPinStatus.pinSaveStarted();
                long saveId = pinSaveId;
                String formName = pinDraftName;
                String formNote = pinDraftNote;
                pinIo.execute(() -> {
                    try {
                        boolean inserted = pinStore.save(point);
                        host.runOnUiThread(() -> {
                            if (!active()) {
                                deliverPinSaveOutcome(new TravelPinStatus.PinSaveOutcome(
                                    saveId, true, inserted, position.latitude, position.longitude,
                                    formName, formNote));
                                return;
                            }
                            TravelPinStatus.finishPinSave(saveId);
                            pinSaving = false;
                            pinSaveId = 0;
                            clearPinDraft();
                            editor.dismiss();
                            toast(inserted ? "标记点已保存" : "相同标记已存在");
                            togglePins(true);
                            refreshPins();
                        });
                    } catch (Exception error) {
                        host.runOnUiThread(() -> {
                            if (!active() || !editor.isShowing()) {
                                deliverPinSaveOutcome(new TravelPinStatus.PinSaveOutcome(
                                    saveId, false, false, position.latitude, position.longitude,
                                    formName, formNote));
                                return;
                            }
                            TravelPinStatus.finishPinSave(saveId);
                            pinSaving = false;
                            pinSaveId = 0;
                            save.setEnabled(true);
                            save.setText("保存");
                            cancel.setEnabled(true);
                            // The write failed: hand the form back
                            // editable so it can be fixed and retried.
                            name.setEnabled(true);
                            note.setEnabled(true);
                            editor.setCancelable(true);
                            toast("保存失败，请重试");
                        });
                    }
                });
            });
        });
        editor.show();
    }

    private void choosePinFile() {
        if (TravelPinStatus.importInFlight()) {
            toast("正在导入标记，请等这次完成。");
            return;
        }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        // Some document providers label JSON as text or a generic byte stream. The parser validates content.
        picker.setType("*/*");
        try { host.startActivityForResult(picker, OPEN_PIN_FILE); }
        catch (ActivityNotFoundException error) { toast("设备未提供文件选择器"); }
    }

    /** MainActivity forwards results here; no other Activity or storage permission is required. */
    public boolean handleActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != OPEN_PIN_FILE) return false;
        if (resultCode != Activity.RESULT_OK || data == null || !active()) return true;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            toast("请选择一个标记 JSON 文件");
            return true;
        }
        long importId = TravelPinStatus.beginImport();
        if (importId == 0) {
            toast("正在导入标记，请等这次完成。");
            return true;
        }
        importButton.setEnabled(false);
        importPins(uri, importId);
        return true;
    }

    private void importPins(Uri uri, long importId) {
        // A slow provider must not retain the Activity across rotation.
        var app = host.getApplicationContext();
        PlacesWorkQueues.Pins.importFile(() -> {
            try {
                InputStream in = app.getContentResolver().openInputStream(uri);
                if (in == null) throw new IOException("无法打开文件");
                return MapPinCodec.readAndClose(in);
            } catch (MapPinCodec.InvalidFile error) {
                deliverImportOutcome(importId, false, "未导入：" + error.getMessage());
            } catch (IOException | RuntimeException error) {
                deliverImportOutcome(importId, false, "未导入：无法访问文件");
            }
            return null;
        }, incoming -> {
            // The original panel may already have closed its own store.
            if (!TravelPinStatus.ownsImport(importId)) return;
            int count;
            try (PlaceStore store = new PlaceStore(app, DEVICE_OWNER)) {
                count = store.saveAll(incoming);
            } catch (Exception error) {
                deliverImportOutcome(importId, false, "未导入：保存标记失败");
                return;
            }
            deliverImportOutcome(importId, true,
                    "新增 " + count + " 个，已存在 " + (incoming.size() - count) + " 个");
        });
    }

    // Deliver once to the live panel or leave it for the next resume (#350).
    private static void deliverImportOutcome(long importId, boolean success, String message) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (!TravelPinStatus.ownsImport(importId)) return;
            TravelPinStatus.postImportOutcome(importId, success, message);
            TravelMapPanel current = currentPanel == null ? null : currentPanel.get();
            if (current != null && current.resumed) current.consumeImportOutcome();
        });
    }

    private void consumeImportOutcome() {
        if (!active()) return;
        TravelPinStatus.ImportOutcome outcome = TravelPinStatus.consumeImportOutcome();
        if (outcome != null) applyImportOutcome(outcome.id, outcome.success, outcome.message);
    }

    /**
     * Hands a settled pin save to the successor panel when rotation
     * destroyed this one mid-write (#440); consuming never re-saves.
     */
    private void deliverPinSaveOutcome(TravelPinStatus.PinSaveOutcome outcome) {
        TravelPinStatus.postPinSaveOutcome(outcome);
        TravelMapPanel current = currentPanel == null ? null : currentPanel.get();
        if (current != null && current != this)
            current.host.runOnUiThread(current::consumePinSaveOutcome);
    }

    /**
     * Applies retained pin-save outcomes exactly once (#440), each
     * only to its own operation (#570): an outcome for another pin
     * reports and refreshes, but never clears the current draft or
     * resets its saving flag. A draft restored from before
     * operation ids existed (pinSaveId 0) is matched by its form.
     */
    private void consumePinSaveOutcome() {
        if (!active()) return;
        TravelPinStatus.PinSaveOutcome outcome;
        while ((outcome = TravelPinStatus.consumePinSaveOutcome()) != null) {
            boolean own = outcome.id == pinSaveId
                || (pinSaveId == 0 && pinSaving && pinDraftLat != null
                    && pinDraftLat == outcome.latitude
                    && pinDraftLng == outcome.longitude
                    && pinDraftName.equals(outcome.name)
                    && pinDraftNote.equals(outcome.note));
            if (!own) {
                if (outcome.success) {
                    toast(outcome.inserted ? "标记点已保存" : "相同标记已存在");
                    togglePins(true);
                    refreshPins();
                } else {
                    toast("标记点「" + outcome.name + "」保存失败，请重新添加");
                }
                continue;
            }
            pinSaving = false;
            pinSaveId = 0;
            if (outcome.success) {
                clearPinDraft();
                toast(outcome.inserted ? "标记点已保存" : "相同标记已存在");
                togglePins(true);
                refreshPins();
            } else {
                pinDraftLat = outcome.latitude;
                pinDraftLng = outcome.longitude;
                pinDraftName = outcome.name;
                pinDraftNote = outcome.note;
                toast("保存失败，请重试");
                addPinEditor(new LatLng(outcome.latitude, outcome.longitude));
            }
        }
    }

    /**
     * A recreated panel inherited a submitted save (#440): apply its
     * retained outcome if it already settled, wait for the delivery
     * if the write is still queued, and only when no write can still
     * arrive (process death) hand the form back as unconfirmed.
     */
    private void settleRestoredPinSave(LatLng draftAt) {
        if (!active() || !pinSaving) return;
        TravelPinStatus.PinSaveOutcome outcome;
        boolean running;
        synchronized (TravelPinStatus.class) {
            outcome = pinSaveId != 0
                ? TravelPinStatus.consumePinSaveOutcome(pinSaveId)
                : TravelPinStatus.consumePinSaveOutcome();
            running = TravelPinStatus.pinSaveRunning(pinSaveId)
                || (pinSaveId == 0 && TravelPinStatus.anyPinSaveRunning());
        }
        if (outcome != null) {
            TravelPinStatus.postPinSaveOutcome(outcome);
            consumePinSaveOutcome();
        } else if (!running) {
            pinSaving = false;
            pinSaveId = 0;
            toast("上次保存结果未能确认，请确认后重试");
            addPinEditor(draftAt);
        }
    }

    private void applyImportOutcome(long importId, boolean success, String message) {
        // Only this operation's outcome releases the import gate
        // (#427); if another import somehow holds it, the button
        // stays disabled until that one settles.
        TravelPinStatus.finishImport(importId);
        importButton.setEnabled(!TravelPinStatus.importInFlight());
        // Keep the expand/collapse state the user last chose while
        // the import was reading (#498): success updates the pins
        // and reports the count, but must not reopen a panel that
        // was collapsed back to the map in the meantime. The toggle
        // label's count still refreshes via refreshPins/showPins.
        toast(message);
        if (success) refreshPins();
    }

    /** Translucent glass pill with specular edge; ripple kept over the material. */
    private void glassButton(Button button, int radius, int fg) {
        TravelUi.soften(host, button, 0x00ffffff, fg, radius);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x220a6e7e),
            TravelUi.glass(host, radius), TravelUi.glass(host, radius)));
    }

    private void styleInput(EditText input) {
        input.setBackground(TravelUi.glass(host, 16));
        input.setTextSize(15);
        input.setTextColor(TravelUi.INK);
        input.setHintTextColor(TravelUi.SECONDARY);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
    }

    private void toast(String text) {
        Toast.makeText(host, text, Toast.LENGTH_LONG).show();
    }

    private void state(String title, OnClickListener click) {
        state.setText(title);
        state.setOnClickListener(click);
        stateWrap.setVisibility(View.VISIBLE);
    }

    private void details(String title, String content) {
        showDialog(new AlertDialog.Builder(host).setTitle(title).setMessage(content)
            .setPositiveButton("关闭", null));
    }

    /** Keeps a reference so destroyMap() can dismiss instead of leaking the window on rotation. */
    private void showDialog(AlertDialog.Builder builder) {
        dismissDialog();
        AlertDialog shown = builder.create();
        dialog = shown;
        shown.setOnDismissListener(d -> { if (dialog == shown) dialog = null; });
        shown.show();
    }

    private void dismissDialog() {
        AlertDialog open = dialog;
        dialog = null;
        if (open != null && open.isShowing()) open.dismiss();
    }
}
