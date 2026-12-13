package com.example.travelguide.places;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.amap.api.maps.AMap;
import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.MapView;
import com.amap.api.maps.model.LatLng;
import com.amap.api.maps.model.LatLngBounds;
import com.amap.api.maps.model.BitmapDescriptorFactory;
import com.amap.api.maps.model.Marker;
import com.amap.api.maps.model.MarkerOptions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.example.travelguide.itinerary.ItineraryActivity;
import com.example.travelguide.itinerary.ItineraryRoute;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;

/** Map pin page in the same language as the home map: glass info card and action bar over the map. */
public final class PlacesMapActivity extends Activity {
    static final String REAL_COORDINATES = "real_itinerary_coordinates";
    /** Saved only for a genuine user view, never an auto-frame (#174/#593). */
    private static final String KEY_CAMERA_POSITIONED = "places_map_camera_positioned";
    private MapView mapView;
    private PlacesMapCamera.Framing framing = new PlacesMapCamera.Framing(false);
    private FrameLayout page;
    private LinearLayout bottomBar;
    private TextView status;
    private FrameLayout mapSurface;
    private View consentWrap;
    private View retryWrap;
    private boolean resumed;
    // Load generation (#348): bumped on every (re)load and on
    // destroy, so a late callback from a superseded MapView is
    // ignored instead of overwriting the reload in progress.
    private int mapGeneration;
    private boolean mapLoaded;
    // Markers actually on the map, so a redraw (#565) removes the
    // drawn ones first instead of stacking duplicates.
    private final ArrayList<Marker> drawnMarkers = new ArrayList<>();
    private final Runnable loadTimeout = this::slowLoad;
    private ArrayList<String> names, labels, ids;
    private boolean[] realCoordinates;
    // Saved-list entry (#812): only the account selector arrives;
    // this page reads the saved set itself off-thread.
    private static final String EXTRA_SAVED_ACCOUNT = "saved_account";
    private String savedAccount;
    private TextView titleView;
    private Button externalButton;
    private static final String STATE_PICKER_SELECTION = "places_map_picker_selection";
    private static final String STATE_PLANNER_PENDING = "places_map_planner_pending";
    // Unfinished supplement open (#475): saved so rotation during the
    // saved-places read resumes it instead of swallowing the tap.
    private final PendingPlannerOpen plannerOpen = new PendingPlannerOpen();
    private Button itineraryButton;
    // Unsubmitted picker checks (place IDs), saved across recreation (#241).
    private final ArrayList<String> pickerSelection = new ArrayList<>();
    private double[] coords;

    /**
     * The one way in: every entry (places list/detail, notebook pin) builds
     * the same extras, so a saved place keeps its id and plannable-coordinate
     * flag whichever door it came through (#171). Only coordinate-bearing
     * places are pinned; returns null when none remain. The flag is
     * routeStop() != null, so demo/invalid stops stay unplannable.
     */
    static Intent intent(Context context, List<Place> places) {
        ArrayList<String> names = new ArrayList<>(), ids = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<double[]> coordinates = new ArrayList<>();
        ArrayList<Boolean> real = new ArrayList<>();
        if (places != null) for (Place place : places) {
            if (place == null || !place.hasCoordinates()) continue;
            names.add(place.name);
            ids.add(place.id);
            labels.add(place.demo ? "本地示例" : PinLabels.plannerDetail(MapPinCodec.isLocalMarker(place),
                    place.description, place.address,
                    place.latitude, place.longitude));
            coordinates.add(new double[]{place.longitude, place.latitude});
            real.add(place.routeStop() != null);
        }
        if (names.isEmpty()) return null;
        double[] points = new double[names.size() * 2];
        boolean[] routeCoordinates = new boolean[names.size()];
        for (int i = 0; i < names.size(); i++) {
            points[i * 2] = coordinates.get(i)[0];
            points[i * 2 + 1] = coordinates.get(i)[1];
            routeCoordinates[i] = real.get(i);
        }
        return new Intent(context, PlacesMapActivity.class)
            .putStringArrayListExtra("names", names)
            .putStringArrayListExtra("ids", ids)
            .putStringArrayListExtra("labels", labels)
            .putExtra("coordinates", points)
            .putExtra(REAL_COORDINATES, routeCoordinates)
            .putExtra("configured", AmapGate.hasConfiguredKey(context));
    }

    /**
     * The whole saved list on the map (#812): the launch carries
     * only the account selector, however many places are saved;
     * this page reads the same coordinate-bearing saved set the
     * list rendered. Nothing is truncated to fit the handoff.
     */
    static Intent savedListIntent(Context context, String accountId) {
        return new Intent(context, PlacesMapActivity.class)
            .putExtra(EXTRA_SAVED_ACCOUNT, accountId)
            .putExtra("configured", AmapGate.hasConfiguredKey(context));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            ArrayList<String> restoredSelection =
                state.getStringArrayList(STATE_PICKER_SELECTION);
            if (restoredSelection != null) pickerSelection.addAll(restoredSelection);
            plannerOpen.restore(state.getBoolean(STATE_PLANNER_PENDING, false));
        }
        savedAccount = getIntent().getStringExtra(EXTRA_SAVED_ACCOUNT);
        if (savedAccount != null) {
            // Filled by loadSavedPlaces once the read lands (#812);
            // the glass chrome below shows the loading state.
            names = new ArrayList<>();
            labels = new ArrayList<>();
            ids = new ArrayList<>();
            coords = new double[0];
            realCoordinates = new boolean[0];
        } else {
            names = getIntent().getStringArrayListExtra("names");
            labels = getIntent().getStringArrayListExtra("labels");
            ids = getIntent().getStringArrayListExtra("ids");
            coords = getIntent().getDoubleArrayExtra("coordinates");
            realCoordinates = getIntent().getBooleanArrayExtra(REAL_COORDINATES);
            if (names == null || names.isEmpty() || labels == null || labels.size() != names.size()
                    || coords == null || coords.length != names.size() * 2) {
                finish();
                return;
            }
        }
        page = new FrameLayout(this);
        TravelUi.inset(this, page);

        mapSurface = new FrameLayout(this);
        mapSurface.setBackground(TravelUi.mapBackdrop());
        page.addView(mapSurface, new FrameLayout.LayoutParams(-1, -1));

        // Top floating glass info card: back, place name, status caption.
        LinearLayout info = TravelUi.column(this);
        info.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout infoRow = new LinearLayout(this);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        Button back = glassPill("返回地点", TravelUi.BLUE, v -> finish());
        back.setMinHeight(dp(40));
        back.setPadding(dp(14), 0, dp(14), 0);
        infoRow.addView(back, new LinearLayout.LayoutParams(-2, dp(40)));
        TextView title = TravelUi.text(this,
            names.isEmpty() ? "我的收藏" : names.get(0), 17, TravelUi.INK, true);
        titleView = title;
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.leftMargin = dp(12);
        infoRow.addView(title, titleParams);
        info.addView(infoRow);
        status = TravelUi.text(this, savedAccount != null
                ? "正在读取收藏…" : "地图定位 · " + names.size() + " 个高德坐标",
            13, TravelUi.SECONDARY, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(8);
        info.addView(status, statusParams);
        FrameLayout.LayoutParams top = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        top.setMargins(dp(16), dp(12), dp(16), 0);
        View infoWrap = TravelUi.glassWrap(this, mapSurface, info, 26);
        page.addView(infoWrap, top);

        // Bottom glass action bar; a consent pill can dock above it.
        bottomBar = TravelUi.column(this);
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(dp(10), dp(10), dp(10), dp(10));
        actions.setGravity(Gravity.CENTER_VERTICAL);
        Button external = pill(names.size() == 1 ? "在高德地图打开" : "在高德地图打开第一处",
            0xe60a6e7e, TravelUi.WHITE, v -> openExternal(0));
        externalButton = external;
        // Until the saved read lands there is no first place to
        // open and no own points to plan from (#812).
        external.setEnabled(savedAccount == null);
        external.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        actions.addView(external, new LinearLayout.LayoutParams(0, -2, 1));
        Button itinerary = glassPill("AI 行程", TravelUi.BLUE,
            v -> openPlanner());
        itineraryButton = itinerary;
        itinerary.setEnabled(savedAccount == null);
        itinerary.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams itineraryParams = new LinearLayout.LayoutParams(-2, -2);
        itineraryParams.leftMargin = dp(10);
        itinerary.setPadding(dp(18), 0, dp(18), 0);
        actions.addView(itinerary, itineraryParams);
        bottomBar.addView(TravelUi.glassWrap(this, mapSurface, actions, 26),
            new LinearLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        bottom.setMargins(dp(16), 0, dp(16), dp(12));
        page.addView(bottomBar, bottom);

        setContentView(page);
        // Map page: only the floating chrome enters, never the map surface.
        TravelUi.reveal(infoWrap);
        TravelUi.reveal(bottomBar, TravelUi.STAGGER_STEP_MS);
        if (savedAccount != null) loadSavedPlaces(state);
        else startMap(state);
    }

    /**
     * Read the account's coordinate-bearing saved places (#812) --
     * the same set the saved list rendered -- then start the map
     * exactly as the direct-extras entry does. An empty or failed
     * read is named in place; nothing is silently truncated.
     */
    private void loadSavedPlaces(Bundle state) {
        String account = savedAccount;
        new Thread(() -> {
            List<Place> places = null;
            try (PlaceStore store = new PlaceStore(this, account)) {
                places = new ArrayList<>();
                for (Place place : store.list())
                    if (place != null && place.hasCoordinates()) places.add(place);
            } catch (Exception failed) { /* named below */ }
            List<Place> loaded = places;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (loaded == null) {
                    status.setText("暂时无法读取收藏，请返回重试。");
                    return;
                }
                if (loaded.isEmpty()) {
                    status.setText("收藏里还没有带坐标的地点。");
                    return;
                }
                names = new ArrayList<>();
                labels = new ArrayList<>();
                ids = new ArrayList<>();
                coords = new double[loaded.size() * 2];
                realCoordinates = new boolean[loaded.size()];
                for (int i = 0; i < loaded.size(); i++) {
                    Place place = loaded.get(i);
                    names.add(place.name);
                    ids.add(place.id);
                    labels.add(place.demo ? "本地示例" : PinLabels.plannerDetail(
                        MapPinCodec.isLocalMarker(place),
                        place.description, place.address,
                        place.latitude, place.longitude));
                    coords[i * 2] = place.longitude;
                    coords[i * 2 + 1] = place.latitude;
                    realCoordinates[i] = place.routeStop() != null;
                }
                titleView.setText(names.get(0));
                status.setText("地图定位 · " + names.size() + " 个高德坐标");
                externalButton.setText(names.size() == 1
                    ? "在高德地图打开" : "在高德地图打开第一处");
                externalButton.setEnabled(true);
                itineraryButton.setEnabled(true);
                startMap(state);
            });
        }).start();
    }

    private void startMap(Bundle state) {
        // Rotation swallowed this tap mid-read (#475): resume the same
        // supplement open once the page is up; it only opens the
        // picker (or reports the read failure), never submits a plan.
        if (plannerOpen.savedPending()) page.post(this::openPlanner);
        if (!getIntent().getBooleanExtra("configured", false)) {
            status.setText("未配置高德 Android 地图 Key。可在高德地图查看坐标。");
            return;
        }
        if (!AmapGate.supportsMapAbi()) {
            status.setText("此设备不支持此版本的高德原生地图 SDK。可在高德地图查看坐标。");
            return;
        }
        if (AmapGate.hasConsent(this)) initMap(state);
        else askConsent();
    }

    /** Translucent glass pill with specular edge; ripple kept over the material. */
    private Button glassPill(String label, int fg, View.OnClickListener action) {
        Button button = pill(label, 0x00ffffff, fg, action);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x220a6e7e),
            TravelUi.glass(this, 20), TravelUi.glass(this, 20)));
        return button;
    }

    private Button pill(String label, int bg, int fg, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        TravelUi.soften(this, button, bg, fg, 20);
        button.setOnClickListener(action);
        return button;
    }

    /**
     * AI itinerary entry (#331). This page may hold a single saved
     * place, which alone can never fill the three-stop picker; when
     * the page's own plannable points are short of three, supplement
     * them from the saved places (deduped by id, this page's places
     * pre-checked) so the user can actually complete the selection
     * here. A read failure is named, never silently treated as "no
     * saved places"; a genuinely short saved list still reaches the
     * picker's own minimum-stop explanation. But the supplement is
     * optional once this page's own points already meet the entry
     * minimum (#771: one stop on the new plan-trip entry), so its
     * failure then only names the missing supplement and planning
     * continues with the map's own points; it blocks only below the
     * minimum (legacy three, or zero own points). No place is
     * invented and the single-point map framing is untouched.
     */
    private void openPlanner() {
        if (isFinishing() || isDestroyed()) return;
        ArrayList<ItineraryRoute.Stop> own = routeCandidates();
        // Distinct plannable ids, not raw rows (#622): the same
        // POI listed twice ([A, B, B]) is two stops, and counting
        // rows skipped the supplement only for the picker to
        // dedupe to two and strand the user at its three-stop
        // notice. This is the picker's own plannableIds rule.
        if (ItineraryRoute.plannableIds(own).size() >= 3) {
            plannerOpen.finished();
            // labels already carries each place's address (marker snippet).
            ItineraryActivity.chooseFrom(this, names, ids, labels, routeCandidates(),
                    pickerSelection);
            return;
        }
        int minStops = ItineraryActivity.plannerMinStops();
        plannerOpen.request();
        if (!plannerOpen.tryStart()) return;
        Button trigger = itineraryButton;
        if (trigger != null) trigger.setEnabled(false);
        new Thread(() -> {
            List<Place> saved = null;
            try { saved = SavedPlaceLinks.savedWithCoordinates(this); }
            catch (Exception failed) { /* named below, not an empty list */ }
            List<Place> supplement = saved;
            runOnUiThread(() -> {
                if (trigger != null) trigger.setEnabled(true);
                // Destroyed mid-read: stay pending in saved state so
                // the recreated page resumes this open (#475).
                if (isFinishing() || isDestroyed()) return;
                plannerOpen.finished();
                List<Place> supplementPlaces = supplement;
                if (supplementPlaces == null) {
                    // Optional supplement failed (#771): with enough
                    // own points for this entry, name it and plan
                    // with the map's points; below the minimum the
                    // supplement was the only way to reach it, so
                    // keep blocking instead of inventing places.
                    if (ItineraryRoute.plannableIds(own).size() >= minStops) {
                        Toast.makeText(this, "无法读取收藏，先用地图上的地点规划。",
                            Toast.LENGTH_SHORT).show();
                        supplementPlaces = List.of();
                    } else {
                        Toast.makeText(this, "无法读取收藏，暂时不能补选地点。",
                            Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                ArrayList<String> allNames = new ArrayList<>(names);
                ArrayList<String> allIds = new ArrayList<>(ids == null ? List.of() : ids);
                ArrayList<String> allLabels = new ArrayList<>(labels);
                ArrayList<ItineraryRoute.Stop> stops = new ArrayList<>(own);
                HashSet<String> seenIds = new HashSet<>(allIds);
                for (Place place : supplementPlaces) {
                    if (!seenIds.add(place.id)) continue;
                    allNames.add(place.name);
                    allIds.add(place.id);
                    allLabels.add(place.demo ? "本地示例" : PinLabels.plannerDetail(MapPinCodec.isLocalMarker(place),
                    place.description, place.address,
                    place.latitude, place.longitude));
                    ItineraryRoute.Stop stop = place.routeStop();
                    if (stop != null) stops.add(stop);
                }
                // The place this map is about starts checked, so
                // supplementing never drops it from the trip — but
                // only on a first open. An unsubmitted selection
                // (restored after rotation, #241) is the user's own:
                // re-adding a place they explicitly unchecked would
                // smuggle it back into the trip (#428). An empty
                // selection means first open, or a cancel that
                // cleared it (#401), so pre-checking is right there.
                if (pickerSelection.isEmpty()) {
                    for (ItineraryRoute.Stop stop : own) {
                        if (!pickerSelection.contains(stop.id) && pickerSelection.size() < 3)
                            pickerSelection.add(stop.id);
                    }
                }
                ItineraryActivity.chooseFrom(this, allNames, allIds, allLabels, stops,
                        pickerSelection);
            });
        }).start();
    }

    private ArrayList<ItineraryRoute.Stop> routeCandidates() {
        ArrayList<ItineraryRoute.Stop> stops = new ArrayList<>();
        boolean[] real = realCoordinates;
        if (ids == null || ids.size() != names.size() || real == null || real.length != names.size()) return stops;
        for (int i = 0; i < names.size(); i++) {
            if (!real[i]) continue;
            try {
                // Same normalization as Place.routeStop() (#472): the
                // Intent carries the stored name, and an old multi-line
                // one must not drop this place from its own map's
                // planner while the saved list accepts it. Id and
                // coordinates stay exactly as carried.
                stops.add(new ItineraryRoute.Stop(ids.get(i),
                    Place.routeName(names.get(i)), coords[i * 2], coords[i * 2 + 1]));
            } catch (IllegalArgumentException invalid) { /* Do not attach untrusted coordinates. */ }
        }
        return stops;
    }

    private int dp(int value) {
        return TravelUi.dp(this, value);
    }

    private void askConsent() {
        status.setText("启用应用内地图前，请先确认高德地图隐私条款。");
        new AlertDialog.Builder(this).setTitle("高德地图隐私")
                .setMessage("应用内地图由高德地图 SDK 提供，加载地图需联网。不授权定位权限，也不会使用你的当前位置。你可先查看高德隐私政策，再决定是否使用应用内地图。")
                .setNeutralButton("查看高德隐私政策", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AmapGate.PRIVACY_URL))); }
                    catch (ActivityNotFoundException e) { Toast.makeText(this, "没有可打开网页的应用", Toast.LENGTH_SHORT).show(); }
                    status.setText("可返回本页后点「启用应用内地图」。");
                    addConsentButton();
                })
                .setNegativeButton("不同意", (d, w) -> {
                    status.setText("未启用应用内地图。"); addConsentButton();
                })
                .setPositiveButton("同意并继续", (d, w) -> {
                    AmapGate.grantConsent(this);
                    initMap(null);
                }).setOnCancelListener(d -> addConsentButton()).show();
    }

    private void addConsentButton() {
        if (page.findViewWithTag("amapConsent") != null) return;
        Button button = pill("启用应用内地图", 0x00ffffff, TravelUi.BLUE, v -> askConsent());
        button.setTag("amapConsent");
        button.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        button.setMinHeight(dp(44));
        button.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(44));
        params.gravity = Gravity.END;
        params.bottomMargin = dp(10);
        consentWrap = TravelUi.glassWrap(this, mapSurface, button, 22);
        bottomBar.addView(consentWrap, 0, params);
    }

    /** In-place retry after a load timeout (#348); external open stays. */
    private void addRetryButton() {
        showRetryButton("重试加载地图", v -> retryMap());
    }

    /**
     * Redraw offer after markers fell short on a loaded base map
     * (#565): the base map is not loading any more, so the retry
     * redraws markers in place instead of reloading the map.
     */
    private void addRedrawButton() {
        showRetryButton("重新绘制标记", v -> redrawMarkers());
    }

    private void showRetryButton(String label, View.OnClickListener action) {
        removeRetryButton();
        Button button = pill(label, 0x00ffffff, TravelUi.BLUE, action);
        button.setTag("amapRetry");
        button.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        button.setMinHeight(dp(44));
        button.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(44));
        params.gravity = Gravity.END;
        params.bottomMargin = dp(10);
        retryWrap = TravelUi.glassWrap(this, mapSurface, button, 22);
        bottomBar.addView(retryWrap, 0, params);
    }

    private void removeRetryButton() {
        if (retryWrap != null) {
            bottomBar.removeView(retryWrap);
            retryWrap = null;
        }
    }

    private void retryMap() {
        if (page != null) page.removeCallbacks(loadTimeout);
        removeRetryButton();
        drawnMarkers.clear();
        mapLoaded = false;
        MapView old = mapView;
        mapView = null;
        if (old != null) {
            mapSurface.removeView(old);
            try { old.onDestroy(); } catch (RuntimeException | LinkageError ignored) { }
        }
        initMap(null);
    }

    /** The SDK never reported loaded within the finite wait (#348). */
    private void slowLoad() {
        if (mapLoaded || mapView == null || isDestroyed() || !resumed) return;
        status.setText("应用内地图加载超时，底图暂不可用。可重试，或在高德地图打开。");
        addRetryButton();
    }

    private void scheduleLoadTimeout() {
        if (page == null) return;
        page.removeCallbacks(loadTimeout);
        if (resumed && !mapLoaded && mapView != null)
            page.postDelayed(loadTimeout, PlacesMapCamera.LOAD_WAIT_MS);
    }

    private void initMap(Bundle state) {
        if (mapView != null) return;
        // A non-null state alone is not a restored camera: recreation
        // before the map ever loaded (or after a failed init) saved no
        // user view, so only the saved flag keeps the camera. The
        // consent/retry paths pass null and always cold-start.
        framing = new PlacesMapCamera.Framing(
            state != null && state.getBoolean(KEY_CAMERA_POSITIONED, false));
        try {
            AmapGate.initMapPrivacy(this);
            mapView = new MapView(this);
            mapSurface.addView(mapView, 0, new FrameLayout.LayoutParams(-1, -1));
            mapView.onCreate(state);
            if (resumed) mapView.onResume();
            var map = mapView.getMap();
            map.getUiSettings().setLogoBottomMargin(dp(92));
            // No SDK zoom buttons (the home map hides them too):
            // pinch/double-tap below are the manual zooms, and both
            // claim the camera so a marker redraw never yanks a
            // view the user chose (#593).
            map.getUiSettings().setZoomControlsEnabled(false);
            MapView current = mapView;
            map.setOnMapTouchListener(event -> {
                if (mapView == current)
                    framing.touchAction(event.getActionMasked());
            });
            map.setAMapGestureListener(new com.amap.api.maps.model.AMapGestureListener() {
                @Override public void onDoubleTap(float x, float y) {
                    if (mapView == current) framing.doubleTapZoom();
                }
                @Override public void onSingleTap(float x, float y) { }
                @Override public void onFling(float velocityX, float velocityY) { }
                @Override public void onScroll(float distanceX, float distanceY) { }
                @Override public void onLongPress(float x, float y) { }
                @Override public void onDown(float x, float y) { }
                @Override public void onUp(float x, float y) { }
                @Override public void onMapStable() { }
            });
            if (consentWrap != null) {
                bottomBar.removeView(consentWrap);
                consentWrap = null;
            }
            status.setText("正在加载应用内高德地图 · " + names.size() + " 个点");
            final int generation = ++mapGeneration;
            mapLoaded = false;
            scheduleLoadTimeout();
            map.setOnMapLoadedListener(() -> {
                if (mapView == null || isDestroyed()
                        || !PlacesMapCamera.isCurrentLoad(generation, mapGeneration)) return;
                // The base map loaded: that fact stands whatever the
                // markers do (#565). Timeout/retry for loading are
                // done; marker shortfalls get their own status and
                // redraw offer from drawMarkersOnMap.
                mapLoaded = true;
                if (page != null) page.removeCallbacks(loadTimeout);
                drawMarkersOnMap(map);
            });
        } catch (RuntimeException | LinkageError e) {
            if (page != null) page.removeCallbacks(loadTimeout);
            if (mapView != null) {
                mapSurface.removeView(mapView);
                try { mapView.onDestroy(); } catch (RuntimeException | LinkageError ignored) { }
                mapView = null;
            }
            status.setText("无法初始化应用内地图。请检查 Android Key 或使用高德地图打开。");
            // Consent already granted and still standing (#595): a
            // plain retry, not the terms again. Only a missing
            // consent reopens the consent entry. The external Amap
            // entry in the bottom bar stays either way.
            if (AmapGate.hasConsent(this)) addRetryButton();
            else addConsentButton();
        }
    }

    /**
     * Draw all markers on the loaded base map and settle the status
     * (#565): each marker is guarded, drawn markers stay, a
     * shortfall is named and offers an in-place redraw, and the
     * status never stays on the loading text. The camera frames
     * the drawn markers unless the user owns the view or a complete
     * set was already framed (#174/#593); a camera failure likewise
     * offers redraw instead of escaping the callback.
     */
    private void drawMarkersOnMap(AMap map) {
        LatLngBounds.Builder bounds = LatLngBounds.builder();
        LatLng[] first = {null};
        boolean[] hasDifferentPoint = {false};
        int drawn = PlacesMapCamera.drawMarkers(names.size(), i -> {
            LatLng point = new LatLng(coords[i * 2 + 1], coords[i * 2]);
            // Glass pin drawn in code; title/snippet and tap
            // semantics unchanged. addMarker returns null when the
            // SDK fails to draw (#347): only drawn markers count,
            // frame the camera, and may be claimed in the header.
            Marker marker = map.addMarker(new MarkerOptions().position(point)
                .title(names.get(i)).snippet(labels.get(i)).anchor(0.5f, 1f)
                .icon(BitmapDescriptorFactory.fromBitmap(
                    GlassDetails.glassPin(this, null, names.size() == 1))));
            if (marker == null) return false;
            drawnMarkers.add(marker);
            if (first[0] == null) first[0] = point;
            else if (!first[0].equals(point)) hasDifferentPoint[0] = true;
            bounds.include(point);
            return true;
        });
        status.setText(PlacesMapCamera.markerStatus(drawn, names.size()));
        boolean cameraFailed = false;
        try {
            PlacesMapCamera.InitialMove move = framing.moveFor(hasDifferentPoint[0]);
            if (move == PlacesMapCamera.InitialMove.ALL_POINTS)
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), 64));
            else if (move == PlacesMapCamera.InitialMove.SINGLE_POINT && first[0] != null)
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(first[0], 15f));
        } catch (RuntimeException | LinkageError cameraError) {
            cameraFailed = true;
        }
        // A partial draw frames what drew but claims nothing: the
        // recovery redraw must frame the full set (#593). Nothing
        // drawn likewise frames later (#347).
        framing.framed(drawn, names.size(), cameraFailed);
        if (drawn < names.size() || cameraFailed) addRedrawButton();
        else removeRetryButton();
    }

    /** Redraw markers in place on the already-loaded base map (#565). */
    private void redrawMarkers() {
        if (mapView == null || isDestroyed() || !mapLoaded) return;
        for (Marker marker : drawnMarkers) {
            try { marker.remove(); } catch (RuntimeException | LinkageError ignored) { }
        }
        drawnMarkers.clear();
        drawMarkersOnMap(mapView.getMap());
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

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (mapView != null) mapView.onResume();
        scheduleLoadTimeout();
    }
    @Override protected void onPause() {
        resumed = false;
        if (page != null) page.removeCallbacks(loadTimeout);
        if (mapView != null) mapView.onPause();
        super.onPause();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(STATE_PICKER_SELECTION, new ArrayList<>(pickerSelection));
        state.putBoolean(STATE_PLANNER_PENDING, plannerOpen.savedPending());
        super.onSaveInstanceState(state);
        if (mapView != null) {
            mapView.onSaveInstanceState(state);
            // Only a genuine user view may suppress the next
            // instance's framing; an auto-frame reframes the same
            // set identically, and rotating before the map loaded
            // (or after a partial draw) must still frame (#174/#593).
            state.putBoolean(KEY_CAMERA_POSITIONED, framing.userOwned());
        }
    }
    @Override protected void onDestroy() {
        mapGeneration++;
        if (page != null) page.removeCallbacks(loadTimeout);
        if (mapView != null) mapView.onDestroy();
        super.onDestroy();
    }
}
