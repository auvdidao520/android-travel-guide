package com.example.travelguide.places;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.amap.api.maps.AMap;
import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.TextureMapView;
import com.amap.api.maps.model.LatLng;
import com.amap.api.maps.model.Marker;
import com.amap.api.maps.model.MarkerOptions;
import com.example.travelguide.R;
import com.example.travelguide.ui.TravelUi;
import com.qmdeve.liquidglass.widget.LiquidGlassView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns the live AMap surface and reports honest disabled states without creating a fake map. */
public final class TravelMapPanel extends FrameLayout {
    private static final String MAP_STATE = "home_native_map";
    private static final long LOAD_WAIT_MS = 12_000L;
    private static final String PIN_OPEN = "home_travel_pins_open";
    private static final String DEVICE_OWNER = "device-local";
    private static final int OPEN_PIN_FILE = 7712;

    private final Activity host;
    private final Button state;
    private final FrameLayout mapSurface;
    private final LinearLayout pinPanel;
    private final LinearLayout pinRows;
    private final ImageButton pinToggle;
    private final TextView pinCount;
    private final Button importButton;
    private final TextView pinStatus;
    private final PlaceStore pinStore;
    private final ExecutorService pinIo = Executors.newSingleThreadExecutor();
    private final Map<String, Marker> markers = new HashMap<>();
    private List<Place> pins = new ArrayList<>();
    private final Runnable loadTimeout = this::slowLoad;
    private TextureMapView mapView;
    private final LinearLayout dock;
    private View header;
    private AlertDialog dialog;
    private boolean resumed, destroyed, ready;

    public TravelMapPanel(Activity host, Bundle savedState) {
        super(host);
        this.host = host;
        pinStore = new PlaceStore(host.getApplicationContext(), DEVICE_OWNER);
        mapSurface = new FrameLayout(host);
        mapSurface.setBackgroundColor(TravelUi.BACKGROUND);
        addView(mapSurface, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        dock = TravelUi.column(host);
        LayoutParams lower = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lower.setMargins(dp(15), 0, dp(15), dp(9));
        // Keep the floating controls’ shadow inside the map canvas.
        dock.setClipChildren(false);
        addView(dock, lower);
        dock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionChrome());

        FrameLayout pinChip = new FrameLayout(host);
        pinChip.setBackground(TravelUi.glass(host, 24));
        pinChip.setElevation(dp(4));
        pinToggle = TravelUi.iconButton(host, R.drawable.ico_pins, "展开标记点", 0, TravelUi.BLUE);
        pinToggle.setOnClickListener(v -> togglePins(pinPanelIsClosed()));
        pinChip.addView(pinToggle, new LayoutParams(-1, -1));
        pinCount = TravelUi.text(host, "", 9, TravelUi.ON_ACTION, true);
        pinCount.setBackground(TravelUi.fill(TravelUi.BLUE, dp(8)));
        pinCount.setGravity(Gravity.CENTER);
        pinCount.setPadding(dp(3), 0, dp(3), 0);
        pinCount.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams badge = new LayoutParams(-2, dp(14), Gravity.TOP | Gravity.END);
        badge.setMarginEnd(dp(3));
        badge.topMargin = dp(2);
        pinChip.addView(pinCount, badge);
        LinearLayout.LayoutParams pinAction = new LinearLayout.LayoutParams(dp(48), dp(48));
        pinAction.gravity = Gravity.END;
        pinAction.bottomMargin = dp(7);
        dock.addView(pinChip, pinAction);
        pinPanel = TravelUi.column(host);
        pinPanel.setBackground(TravelUi.glass(host, 17));
        pinPanel.setPadding(dp(8), dp(3), dp(8), dp(4));
        LinearLayout.LayoutParams pinContainer = new LinearLayout.LayoutParams(-1, -2);
        pinContainer.bottomMargin = dp(7);
        dock.addView(pinPanel, pinContainer);
        pinStatus = TravelUi.text(host, "正在读取本机标记点…", 13, TravelUi.INK, false);
        pinPanel.addView(pinStatus);
        importButton = button("导入标记 JSON", v -> choosePinFile());
        pinPanel.addView(importButton);
        ScrollView pinScroll = new ScrollView(host);
        pinRows = TravelUi.column(host);
        pinScroll.addView(pinRows);
        pinPanel.addView(pinScroll, new LinearLayout.LayoutParams(-1, dp(128)));
        togglePins(savedState != null && savedState.getBoolean(PIN_OPEN));
        state = new Button(host);
        TravelUi.soften(host, state, 0x00ffffff, TravelUi.SECONDARY, 14);
        state.setTextSize(13);
        LayoutParams notice = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.TOP | Gravity.START);
        notice.setMarginStart(dp(15));
        mapSurface.addView(state, notice);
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
    }

    /** Sample only the map sibling, never the dock or the glass itself. */
    public View glassSearch(View search) {
        if (Build.VERSION.SDK_INT < 33) {
            FrameLayout fallback = new FrameLayout(host);
            fallback.setBackground(TravelUi.glass(host, 24));
            fallback.addView(search, new LayoutParams(-1, -1));
            return fallback;
        }
        LiquidGlassView lens = new LiquidGlassView(host);
        // Some renderers do not expose map texture pixels to a View capture.
        // Keep a readable material under the shader, even when no texture is present.
        lens.setBackground(TravelUi.glass(host, 24));
        lens.setCornerRadius(dp(24));
        lens.setRefractionHeight(dp(12));
        lens.setRefractionOffset(dp(20));
        lens.setBlurRadius(dp(4));
        lens.setDispersion(.08f);
        lens.setTintAlpha(.24f);
        lens.bind(mapSurface);
        lens.addView(search, new ViewGroup.LayoutParams(-1, -1));
        return lens;
    }

    public void setChrome(View controls, View navigation) {
        header = controls;
        LayoutParams top = new LayoutParams(-1, -2, Gravity.TOP);
        top.setMargins(dp(15), dp(9), dp(15), 0);
        addView(controls, top);
        dock.addView(navigation, TravelUi.floatingDockParams());
        controls.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionChrome());
    }

    private void positionChrome() {
        int topSpace = header == null ? 0 : header.getBottom();
        int bottomSpace = dock.getHeight() + dp(9);
        state.setTranslationY(topSpace + dp(3));
        if (mapView != null) mapView.getMap().getUiSettings().setLogoBottomMargin(bottomSpace + dp(7));
    }

    private void askConsent() {
        showDialog(new AlertDialog.Builder(host)
            .setTitle("高德地图")
            .setMessage("本页使用高德地图 SDK 联网加载地图，不读取当前位置。请查看高德隐私政策后决定是否启用。")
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
            }));
    }

    private void startMap(Bundle restoredState) {
        if (destroyed || mapView != null || !AmapGate.hasConfiguredKey(host)
                || !AmapGate.supportsMapAbi() || !AmapGate.hasConsent(host)) return;
        ready = false;
        state("地图加载中", v -> details("正在加载", "地图绘制需要网络。"));
        TextureMapView candidate = null;
        try {
            AmapGate.initMapPrivacy(host.getApplicationContext());
            candidate = new TextureMapView(host);
            candidate.onCreate(restoredState);
            TextureMapView current = candidate;
            mapView = candidate;
            var map = candidate.getMap();
            AmapGate.useNightMap(map);
            map.getUiSettings().setZoomControlsEnabled(false);
            map.getUiSettings().setMyLocationButtonEnabled(false);
            positionChrome();
            if (restoredState == null) {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(30.2505, 120.1505), 12f));
            }
            map.setOnMapLongClickListener(point -> host.runOnUiThread(() -> {
                if (active() && ready && mapView == current) addPin(point);
            }));
            map.setOnMapLoadedListener(() -> host.runOnUiThread(() -> {
                if (!destroyed && mapView == current) {
                    ready = true;
                    removeCallbacks(loadTimeout);
                    state.setVisibility(View.GONE);
                    updatePinStatus();
                    renderMarkers();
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
        refreshPins();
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
        state.putBoolean(PIN_OPEN, !pinPanelIsClosed());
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
        dismissDialog();
        pinIo.execute(pinStore::close);
        pinIo.shutdown();
        removeCallbacks(loadTimeout);
        TextureMapView old = mapView;
        mapView = null;
        release(old);
    }

    private void release(TextureMapView view) {
        if (view == null) return;
        markers.clear();
        mapSurface.removeView(view);
        try { view.onDestroy(); }
        catch (RuntimeException | LinkageError ignored) { /* A failed map initialization may not have a renderer. */ }
    }

    private Button button(String label, OnClickListener action) {
        Button b = new Button(host);
        b.setText(label);
        b.setOnClickListener(action);
        TravelUi.soften(host, b, TravelUi.PANEL, TravelUi.BLUE, 12);
        return b;
    }

    private int dp(int value) { return TravelUi.dp(host, value); }

    private boolean active() { return !destroyed && !host.isFinishing() && !host.isDestroyed(); }

    private boolean pinPanelIsClosed() { return pinPanel.getVisibility() != View.VISIBLE; }

    private void togglePins(boolean open) {
        pinPanel.setVisibility(open ? View.VISIBLE : View.GONE);
        updateToggle();
    }

    private void updateToggle() {
        boolean open = !pinPanelIsClosed();
        pinToggle.setSelected(open);
        TravelUi.describeAction(pinToggle, (open ? "收起标记点" : "展开标记点") + "（" + pins.size() + "）");
        pinCount.setText(pins.size() > 99 ? "99+" : Integer.toString(pins.size()));
        pinCount.setVisibility(pins.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void updatePinStatus() {
        pinStatus.setText(ready ? "长按地图可添加标记，也可导入 JSON。"
                : "原生地图可用后才能长按添加；现在仍能导入和查看已保存标记。");
    }

    private void refreshPins() {
        if (!active()) return;
        pinIo.execute(() -> {
            try {
                List<Place> stored = pinStore.list();
                host.runOnUiThread(() -> { if (active()) showPins(stored); });
            } catch (Exception error) {
                host.runOnUiThread(() -> { if (active()) pinStatus.setText("读取本机标记点失败。"); });
            }
        });
    }

    private void showPins(List<Place> stored) {
        pins = stored;
        updateToggle();
        updatePinStatus();
        pinRows.removeAllViews();
        if (pins.isEmpty()) {
            pinRows.addView(TravelUi.text(host, "本机还没有标记点。", 15, TravelUi.INK, false));
        }
        for (Place place : pins) {
            String label = place.demo ? place.name + "（示例）" : place.name;
            pinRows.addView(button(label, v -> focusPin(place)), new LinearLayout.LayoutParams(-1, -2));
        }
        renderMarkers();
    }

    private void renderMarkers() {
        if (!ready || mapView == null) return;
        try {
            AMap map = mapView.getMap();
            for (Marker marker : markers.values()) marker.remove();
            markers.clear();
            for (Place place : pins) {
                if (!place.hasCoordinates()) continue;
                String subtitle = place.description.isEmpty() ? place.address : place.description;
                if (place.demo) subtitle = "本地示例 · " + subtitle;
                Marker marker = map.addMarker(new MarkerOptions().position(coordinates(place))
                        .title(place.name).snippet(subtitle));
                if (marker != null) markers.put(place.id, marker);
            }
        } catch (RuntimeException | LinkageError error) {
            pinStatus.setText("地图标记暂时无法刷新，已保存内容仍在列表。");
        }
    }

    private static LatLng coordinates(Place place) {
        return new LatLng(place.latitude, place.longitude);
    }

    private void focusPin(Place place) {
        if (ready && mapView != null && place.hasCoordinates()) {
            try {
                mapView.getMap().animateCamera(CameraUpdateFactory.newLatLngZoom(coordinates(place), 16f));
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

    private void addPin(LatLng position) {
        LinearLayout form = TravelUi.column(host);
        form.setPadding(dp(18), dp(6), dp(18), 0);
        EditText name = new EditText(host);
        name.setHint("名称（必填）");
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MapPinCodec.MAX_NAME)});
        form.addView(name);
        EditText note = new EditText(host);
        note.setHint("备注（选填）");
        note.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        note.setMaxLines(4);
        note.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MapPinCodec.MAX_NOTE)});
        form.addView(note);
        AlertDialog editor = new AlertDialog.Builder(host).setTitle("添加标记点").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        editor.setOnShowListener(d -> {
            Button save = editor.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(v -> {
                Place point;
                try {
                    point = MapPinCodec.point(name.getText().toString(), note.getText().toString(),
                            position.latitude, position.longitude);
                } catch (IllegalArgumentException error) {
                    name.setError(error.getMessage());
                    return;
                }
                save.setEnabled(false);
                pinIo.execute(() -> {
                    try {
                        boolean inserted = pinStore.save(point);
                        host.runOnUiThread(() -> {
                            if (!active()) return;
                            editor.dismiss();
                            toast(inserted ? "标记点已保存" : "相同标记已存在");
                            togglePins(true);
                            refreshPins();
                        });
                    } catch (Exception error) {
                        host.runOnUiThread(() -> {
                            if (!active() || !editor.isShowing()) return;
                            save.setEnabled(true);
                            toast("保存失败，请重试");
                        });
                    }
                });
            });
        });
        editor.show();
    }

    private void choosePinFile() {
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
        importButton.setEnabled(false);
        pinIo.execute(() -> importPins(uri));
        return true;
    }

    private void importPins(Uri uri) {
        List<Place> incoming;
        try {
            try (InputStream in = host.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("无法打开文件");
                incoming = MapPinCodec.read(in);
            }
        } catch (MapPinCodec.InvalidFile error) {
            host.runOnUiThread(() -> {
                if (!active()) return;
                importButton.setEnabled(true);
                toast("未导入：" + error.getMessage());
            });
            return;
        } catch (IOException | RuntimeException error) {
            host.runOnUiThread(() -> {
                if (!active()) return;
                importButton.setEnabled(true);
                toast("未导入：无法访问文件");
            });
            return;
        }
        try {
            int count = pinStore.saveAll(incoming);
            host.runOnUiThread(() -> {
                if (!active()) return;
                importButton.setEnabled(true);
                togglePins(true);
                toast("新增 " + count + " 个，已存在 " + (incoming.size() - count) + " 个");
                refreshPins();
            });
        } catch (Exception error) {
            host.runOnUiThread(() -> {
                if (!active()) return;
                importButton.setEnabled(true);
                toast("未导入：保存标记失败");
            });
        }
    }

    private void toast(String text) {
        Toast.makeText(host, text, Toast.LENGTH_LONG).show();
    }

    private void state(String title, OnClickListener click) {
        state.setText(title);
        state.setOnClickListener(click);
        state.setVisibility(View.VISIBLE);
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
