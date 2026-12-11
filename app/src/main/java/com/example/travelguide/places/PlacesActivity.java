package com.example.travelguide.places;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.net.ssl.HttpsURLConnection;

import com.example.travelguide.itinerary.ItineraryActivity;
import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.itinerary.ItineraryRoute;

public final class PlacesActivity extends Activity {
    public static final String EXTRA_ACCOUNT_ID = "account_id";
    public static final String EXTRA_START_CATEGORY = "start_category";
    private static final String EXTRA_SAVED = "saved_places";

    public static Intent forSavedPlaces(Activity host) {
        return new Intent(host, PlacesActivity.class)
            .putExtra(EXTRA_ACCOUNT_ID, DeviceItineraryStore.PLACE_OWNER)
            .putExtra(EXTRA_SAVED, true);
    }

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService database = Executors.newSingleThreadExecutor();
    private PoiSearch.Category category = PoiSearch.Category.SIGHT;
    private final List<Place> displayed = new ArrayList<>();
    private int revision;
    private Future<?> query;
    private boolean live, saved, deviceLibrary;
    private PlaceStore store;
    private String mapKey;
    private LinearLayout controls, results;
    private EditText city, keyword;
    private TextView status;
    private Button modeButton, mapButton, searchButton, savedButton;
    private Button[] categoryButtons;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String account = getIntent().getStringExtra(EXTRA_ACCOUNT_ID);
        if (account == null || account.trim().isEmpty()) {
            new AlertDialog.Builder(this).setMessage("请先登录，再打开旅行地点。")
                    .setPositiveButton("返回", (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
            return;
        }
        String startCategory = getIntent().getStringExtra(EXTRA_START_CATEGORY);
        if (startCategory != null) {
            try { category = PoiSearch.Category.valueOf(startCategory); }
            catch (IllegalArgumentException ignored) { category = PoiSearch.Category.SIGHT; }
        }
        deviceLibrary = DeviceItineraryStore.PLACE_OWNER.equals(account);
        store = new PlaceStore(getApplicationContext(), account);
        mapKey = AmapGate.apiKey(this);
        live = !mapKey.isEmpty() && sdkConsent();
        LinearLayout page = column();
        page.setPadding(dp(16), dp(12), dp(16), dp(12));
        page.addView(text("旅行地点", 24, true));
        LinearLayout nav = row();
        searchButton = action("地点搜索", this::search);
        savedButton = action("我的地图标记点", this::loadSaved);
        weight(nav, searchButton); weight(nav, savedButton);
        page.addView(nav);

        controls = column();
        modeButton = action("", () -> {
            if (!live && mapKey.isEmpty()) {
                notice("未配置真实搜索", "高德 Android SDK Key 未配置。可继续用明确标记的示例，真实地点搜索不会使用示例代替。");
                return;
            }
            if (!live && !sdkConsent()) { askSearchConsent(); return; }
            live = !live;
            setMode();
            search();
        });
        controls.addView(modeButton);
        city = new EditText(this);
        city.setSingleLine(true);
        city.setHint("城市，如杭州");
        city.setText("杭州");
        city.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        controls.addView(city);
        keyword = new EditText(this);
        keyword.setSingleLine(true);
        keyword.setHint("关键词，可留空按分类查询");
        keyword.setFilters(new InputFilter[]{new InputFilter.LengthFilter(50)});
        controls.addView(keyword);
        LinearLayout tabs = row();
        PoiSearch.Category[] categories = PoiSearch.Category.values();
        categoryButtons = new Button[categories.length];
        for (int i = 0; i < categories.length; i++) {
            PoiSearch.Category option = categories[i];
            categoryButtons[i] = action(option.label, () -> { category = option; search(); });
            weight(tabs, categoryButtons[i]);
        }
        controls.addView(tabs);
        controls.addView(action("搜索当前分类", this::search));
        page.addView(controls);
        status = text("", 14, false);
        page.addView(status);
        mapButton = action("在地图上查看当前列表", () -> showMap(new ArrayList<>(displayed)));
        page.addView(mapButton);
        page.addView(action("从当前列表选地点排行程", () -> {
            ArrayList<String> names = new ArrayList<>(), ids = new ArrayList<>();
            List<ItineraryRoute.Stop> stops = new ArrayList<>();
            for (Place place : displayed) {
                names.add(place.name);
                ids.add(place.id);
                ItineraryRoute.Stop stop = place.routeStop();
                if (stop != null) stops.add(stop);
            }
            ItineraryActivity.chooseFrom(this, names, ids, stops);
        }));
        ScrollView scroll = new ScrollView(this);
        results = column();
        scroll.addView(results);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);
        setMode();
        if (state != null ? state.getBoolean(EXTRA_SAVED) : getIntent().getBooleanExtra(EXTRA_SAVED, false)) {
            loadSaved();
        } else search();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean(EXTRA_SAVED, saved);
        super.onSaveInstanceState(out);
    }

    private boolean sdkConsent() {
        return AmapGate.hasConsent(this);
    }

    private void askSearchConsent() {
        new AlertDialog.Builder(this).setTitle("高德地图隐私")
                .setMessage("真实地点搜索和应用内地图由高德地图 SDK 提供。搜索时会发送输入的城市和关键词；此功能不请求你的当前位置。你可先查看高德隐私政策，再决定是否启用。")
                .setNeutralButton("查看高德隐私政策", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse(AmapGate.PRIVACY_URL))); }
                    catch (android.content.ActivityNotFoundException e) { notice("无法打开网页", "设备未安装网页浏览器。"); }
                }).setNegativeButton("不同意", null)
                .setPositiveButton("同意并搜索", (d, w) -> {
                    AmapGate.grantConsent(this);
                    live = true;
                    setMode();
                    search();
                }).show();
    }

    private void setMode() {
        city.setEnabled(live);
        modeButton.setText(live ? "真实高德搜索 · 切换到示例" :
                (mapKey.isEmpty() ? "示例模式 · 真实搜索未配置" : "示例模式 · 切换到高德"));
    }

    private void selectScreen(boolean showSaved) {
        saved = showSaved;
        controls.setVisibility(showSaved ? View.GONE : View.VISIBLE);
        searchButton.setEnabled(showSaved);
        savedButton.setEnabled(!showSaved);
        PoiSearch.Category[] categories = PoiSearch.Category.values();
        for (int i = 0; i < categories.length; i++) categoryButtons[i].setEnabled(categories[i] != category);
    }

    private void search() {
        selectScreen(false);
        int token = newRevision();
        String wantedCity = city.getText().toString().trim();
        String words = keyword.getText().toString().trim();
        PoiSearch.Category wantedCategory = category;
        if (!live) {
            render(PoiSearch.demo(wantedCategory, words), "示例：" + wantedCategory.label + "（杭州固定数据，不是实时结果）");
            return;
        }
        if (wantedCity.isEmpty()) {
            status.setText("请输入城市");
            return;
        }
        status.setText("正在搜索高德地点…");
        query = network.submit(() -> {
            try {
                List<Place> places = PoiSearch.live(getApplicationContext(), wantedCategory, wantedCity, words);
                deliver(token, () -> render(places, "高德搜索：" + wantedCity + " · " + wantedCategory.label));
            } catch (com.amap.api.services.core.AMapException error) {
                deliver(token, () -> status.setText("高德搜索失败（错误码 " + error.getErrorCode() + "）。可重试，也可手动切换到示例。"));
            } catch (Exception | LinkageError error) {
                deliver(token, () -> status.setText("无法读取高德搜索结果。请检查网络或配置后重试。"));
            }
        });
    }

    private int newRevision() {
        if (query != null) query.cancel(true);
        displayed.clear();
        results.removeAllViews();
        mapButton.setEnabled(false);
        return ++revision;
    }

    private void deliver(int token, Runnable action) {
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed() && token == revision) action.run(); });
    }

    private void loadSaved() {
        selectScreen(true);
        int token = newRevision();
        status.setText(deviceLibrary ? "正在读取本机收藏…" : "正在读取本账号标记点…");
        database.submit(() -> {
            try {
                List<Place> marks = store.list();
                deliver(token, () -> render(marks, deviceLibrary ? "本机收藏地点" : "我的地图标记点 · 本账号"));
            } catch (Exception e) {
                deliver(token, () -> status.setText(deviceLibrary ? "无法读取本机收藏。" : "无法读取本账号标记点。"));
            }
        });
    }

    private void render(List<Place> places, String title) {
        displayed.addAll(places);
        status.setText(title + " · " + places.size() + " 条");
        mapButton.setEnabled(places.stream().anyMatch(Place::hasCoordinates));
        if (places.isEmpty()) {
            results.addView(text(saved ? "还没有标记点，可从地点详情保存。" : "没有匹配地点。", 16, false));
        }
        for (Place place : places) {
            LinearLayout entry = column();
            entry.setPadding(0, dp(5), 0, dp(7));
            Button item = action(place.name, () -> details(place));
            item.setAllCaps(false);
            entry.addView(item);
            entry.addView(text(place.category + " · " + field(place.address, "地址未提供"), 14, false));
            results.addView(entry);
        }
    }

    private void details(Place place) {
        LinearLayout detail = column();
        detail.setPadding(dp(20), dp(10), dp(20), dp(12));
        detail.addView(text((place.demo ? "本地示例 · 非实时数据" : "来源：高德地点搜索") + " · " + place.category, 14, true));
        if (!place.photo.isEmpty()) {
            ImageView image = new ImageView(this);
            image.setContentDescription(place.name + "照片");
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            detail.addView(image, new LinearLayout.LayoutParams(-1, dp(144)));
            detail.addView(text("照片来源：高德", 13, false));
            loadPhoto(place.photo, image);
        }
        detail.addView(text("简介：" + field(place.description, "未提供"), 16, false));
        detail.addView(text("地址：" + field(place.address, "未提供"), 16, false));
        detail.addView(text("类型：" + field(place.type, "未提供"), 16, false));
        detail.addView(text("开放时间：" + field(place.hours, "未提供"), 16, false));
        String costLabel = place.category.equals("景点") ? "门票：" :
                (place.category.equals("餐饮") ? "参考人均：" : "参考价格：");
        detail.addView(text(costLabel + field(place.cost, "未提供"), 16, false));
        if (place.category.equals("景点"))
            detail.addView(text("建议游览时长：" + field(place.duration, "未提供"), 16, false));
        if (place.hasCoordinates()) detail.addView(text("坐标为高德 GCJ-02", 13, false));
        else detail.addView(text("该地点未提供可用坐标。", 13, false));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(detail);
        AlertDialog alert = new AlertDialog.Builder(this).setTitle(place.name).setView(scroll)
                .setNegativeButton("关闭", null)
                .setNeutralButton("地图定位", null)
                .setPositiveButton("保存标记点", null).create();
        alert.setOnShowListener(d -> {
            Button locate = alert.getButton(AlertDialog.BUTTON_NEUTRAL);
            locate.setEnabled(place.hasCoordinates());
            locate.setOnClickListener(v -> showMap(java.util.Collections.singletonList(place)));
            Button confirm = alert.getButton(AlertDialog.BUTTON_POSITIVE);
            confirm.setEnabled(!saved && place.hasCoordinates());
            confirm.setOnClickListener(v -> {
                confirm.setEnabled(false);
                database.submit(() -> {
                    try {
                        boolean inserted = store.save(place);
                        runOnUiThread(() -> {
                            if (alert.isShowing() && !isFinishing() && !isDestroyed()) {
                                confirm.setText(inserted ? "已保存" : "已存在");
                                detail.addView(text(inserted ? "已加入本账号标记点。" : "此地点已在本账号的标记点中。", 14, false));
                            }
                        });
                    } catch (Exception ex) {
                        runOnUiThread(() -> {
                            if (alert.isShowing() && !isFinishing() && !isDestroyed()) {
                                confirm.setEnabled(true);
                                detail.addView(text("保存失败，请重试。", 14, false));
                            }
                        });
                    }
                });
            });
        });
        alert.show();
    }

    private void loadPhoto(String source, ImageView view) {
        network.submit(() -> {
            HttpsURLConnection connection = null;
            try {
                connection = (HttpsURLConnection) new URL(source).openConnection();
                connection.setConnectTimeout(4000);
                connection.setReadTimeout(4000);
                connection.setInstanceFollowRedirects(false);
                String type = connection.getContentType();
                if (connection.getResponseCode() != 200 || type == null || !type.startsWith("image/")) return;
                byte[] photo;
                try (InputStream stream = connection.getInputStream();
                        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[4096];
                    for (int n; (n = stream.read(buf)) != -1;) {
                        if (out.size() + n > 2_000_000) return;
                        out.write(buf, 0, n);
                    }
                    photo = out.toByteArray();
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(photo, 0, photo.length, opts);
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return;
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = 1;
                while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 800) opts.inSampleSize *= 2;
                Bitmap bitmap = BitmapFactory.decodeByteArray(photo, 0, photo.length, opts);
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) view.setImageBitmap(bitmap); });
            } catch (Exception ignored) {
                runOnUiThread(() -> view.setContentDescription("照片暂不可用"));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private void showMap(List<Place> places) {
        ArrayList<String> names = new ArrayList<>(), ids = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<double[]> coordinates = new ArrayList<>();
        ArrayList<Boolean> real = new ArrayList<>();
        for (Place p : places) {
            if (!p.hasCoordinates()) continue;
            names.add(p.name);
            ids.add(p.id);
            labels.add(p.demo ? "示例坐标，仅用于演示" : p.address);
            coordinates.add(new double[]{p.longitude, p.latitude});
            real.add(p.routeStop() != null);
        }
        if (names.isEmpty()) return;
        double[] points = new double[names.size() * 2];
        boolean[] routeCoordinates = new boolean[names.size()];
        for (int i = 0; i < names.size(); i++) {
            points[i * 2] = coordinates.get(i)[0];
            points[i * 2 + 1] = coordinates.get(i)[1];
            routeCoordinates[i] = real.get(i);
        }
        Intent map = new Intent(this, PlacesMapActivity.class)
                .putStringArrayListExtra("names", names).putStringArrayListExtra("ids", ids).putStringArrayListExtra("labels", labels)
                .putExtra("coordinates", points)
                .putExtra(PlacesMapActivity.REAL_COORDINATES, routeCoordinates).putExtra("configured", !mapKey.isEmpty());
        startActivity(map);
    }

    private void notice(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("好", null).show();
    }

    private String field(String value, String alt) { return value.isEmpty() ? alt : value; }
    private LinearLayout row() { return new LinearLayout(this); }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout;
    }
    private Button action(String label, Runnable task) {
        Button button = new Button(this); button.setText(label); button.setOnClickListener(v -> task.run()); return button;
    }
    private TextView text(String value, int size, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size);
        if (bold) view.setTypeface(null, Typeface.BOLD); return view;
    }
    private void weight(LinearLayout row, View child) { row.addView(child, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1)); }
    private int dp(int px) { return Math.round(px * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() {
        super.onDestroy();
        network.shutdownNow();
        if (store != null) database.submit(store::close);
        database.shutdown();
    }
}
