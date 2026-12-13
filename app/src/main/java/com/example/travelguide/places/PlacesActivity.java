package com.example.travelguide.places;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.net.ssl.HttpsURLConnection;

import com.example.travelguide.OrientedBitmap;
import com.example.travelguide.itinerary.ItineraryActivity;
import com.example.travelguide.itinerary.ItineraryRoute;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.R;

public final class PlacesActivity extends Activity {
    public static final String EXTRA_ACCOUNT_ID = "account_id";
    public static final String EXTRA_START_CATEGORY = "start_category";
    /** Open on the saved-marks screen instead of search (issue #173). */
    public static final String EXTRA_START_SAVED = "start_saved";
    // Search and detail photos run on separate queues so a slow photo
    // from a closed detail cannot block the next search (#170).
    private final PlacesWorkQueues work = new PlacesWorkQueues();
    private final ExecutorService database = Executors.newSingleThreadExecutor();
    private PoiSearch.Category category = PoiSearch.Category.SIGHT;
    private final List<Place> displayed = new ArrayList<>();
    private PlacesSearchState pageState;
    private static final String STATE_CITY = "places_city";
    private static final String STATE_KEYWORD = "places_keyword";
    private static final String STATE_CATEGORY = "places_category";
    private static final String STATE_COMMITTED_CITY = "places_committed_city";
    private static final String STATE_COMMITTED_KEYWORD = "places_committed_keyword";
    private static final String STATE_COMMITTED_CATEGORY = "places_committed_category";
    private static final String STATE_SAVED = "places_saved";
    private static final String STATE_PICKER_SELECTION = "places_picker_selection";
    private static final String STATE_DETAIL_PLACE = "places_detail_place";
    private static final String STATE_LIST_ANCHOR_ID = "places_list_anchor_id";
    private static final String STATE_LIST_ANCHOR_INDEX = "places_list_anchor_index";
    private static final String STATE_LIST_ANCHOR_OFFSET = "places_list_anchor_offset";
    private record SearchResults(List<Place> places, String title) {}
    private SearchResults completedSearch;
    private Future<?> query;
    private Future<?> photoQuery;
    private boolean saved;
    private PlaceStore store;
    private LinearLayout controls, results;
    private ScrollView resultsScroll;
    // Result rows parallel to displayed, for the browsing anchor.
    private final ArrayList<View> resultRowViews = new ArrayList<>();
    // Place being browsed, saved across recreation so rotation
    // returns to it instead of the list top (#701); consumed by
    // the first render after recreation, dropped by a fresh
    // user search.
    private PlacesListAnchor listAnchor = PlacesListAnchor.none();
    private View controlsWrap;
    private EditText city, keyword;
    private TextView status;
    private Button mapButton, searchButton, savedButton, itineraryButton;
    private LinearLayout suggestions;
    private static final String SEARCH_PREFS = "place_search";
    private static final String SEARCH_HISTORY = "history";
    private Button[] categoryButtons;
    // Unsubmitted picker checks (place IDs), saved across recreation so
    // rotation does not make the user re-check places (#241).
    private final ArrayList<String> pickerSelection = new ArrayList<>();
    // Outcome of an accepted place-detail save, retained beyond the
    // detail dialog and across recreation (#497): closing the detail
    // does not cancel the save, so its result must reach this list
    // page (or the restored one), failure with a retry.
    private static final PlaceSaveMailbox<Place> SAVE_MAILBOX =
        new PlaceSaveMailbox<>();
    private final PlaceSaveMailbox.Listener<Place> saveListener =
        this::handlePlaceSaveOutcome;
    private String accountId;
    /** Place whose detail dialog is open, saved across recreation
     *  so rotation reopens it instead of dropping to the list
     *  (#689); cleared when the user closes the detail. */
    private Place openDetail;
    // The open detail's dialog, save button and body, so a save
    // settling after rotation updates this detail instead of only
    // the list status behind it (#696). Cleared on dismiss.
    private AlertDialog openDetailAlert;
    private Button openDetailConfirm;
    private LinearLayout openDetailBody;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String account = getIntent().getStringExtra(EXTRA_ACCOUNT_ID);
        if (account == null || account.trim().isEmpty()) {
            new AlertDialog.Builder(this).setMessage("请先登录，再打开旅行地点。")
                    .setPositiveButton("返回", (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
            return;
        }
        // Rotation recreates the activity: restore the search the user
        // already set up instead of resetting to the intent defaults.
        pageState = PlacesSearchState.initial(
            getIntent().getStringExtra(EXTRA_START_CATEGORY),
            getIntent().getBooleanExtra(EXTRA_START_SAVED, false));
        if (state != null) {
            pageState = PlacesSearchState.restore(
                state.getString(STATE_CITY), state.getString(STATE_KEYWORD),
                state.getString(STATE_CATEGORY),
                state.getString(STATE_COMMITTED_CITY),
                state.getString(STATE_COMMITTED_KEYWORD),
                state.getString(STATE_COMMITTED_CATEGORY),
                state.getBoolean(STATE_SAVED), pageState);
        }
        try { category = PoiSearch.Category.valueOf(pageState.category); }
        catch (IllegalArgumentException ignored) { category = PoiSearch.Category.SIGHT; }
        saved = pageState.saved;
        if (state != null) {
            ArrayList<String> restoredSelection =
                state.getStringArrayList(STATE_PICKER_SELECTION);
            if (restoredSelection != null) pickerSelection.addAll(restoredSelection);
        }
        if (state != null) listAnchor = PlacesListAnchor.restore(
            state.getString(STATE_LIST_ANCHOR_ID),
            state.getInt(STATE_LIST_ANCHOR_INDEX, -1),
            state.getInt(STATE_LIST_ANCHOR_OFFSET));
        // The detail open at rotation time rides the saved state
        // (#689): parse it now, reopen it once the page is built.
        // A place that no longer parses falls back to the list
        // with an explanation, never a silent close.
        Place restoredDetail = null;
        boolean detailUnavailable = false;
        if (state != null && state.containsKey(STATE_DETAIL_PLACE)) {
            try {
                restoredDetail = Place.fromSaved(new org.json.JSONObject(
                    state.getString(STATE_DETAIL_PLACE)));
            } catch (Exception unrestorable) {
                detailUnavailable = true;
            }
        }
        accountId = account;
        store = new PlaceStore(getApplicationContext(), account);
        // Low landscape windows (#820): hero + search controls +
        // status + actions alone exceed the window, so a weight-1
        // results area was allocated zero height and neither
        // results nor the retry card could be seen. Compact windows
        // scroll the whole page together with a floored results
        // height; tall windows keep the fixed-chrome layout.
        int screenHeightDp = getResources().getConfiguration().screenHeightDp;
        boolean compactHeight = screenHeightDp > 0 && screenHeightDp <= 480;
        LinearLayout page = column();
        TravelUi.inset(this, page);

        // Hero banner: deep-lake gradient, title, glass segmented nav sampling the cover.
        FrameLayout heroWrap = new FrameLayout(this);
        GradientDrawable hero = TravelUi.hero();
        hero.setCornerRadius(dp(28));
        // A MATCH_PARENT decoration inside a wrap-content hero can set
        // its measured height to the whole viewport. A background does not
        // participate in measure, so the search controls remain visible.
        heroWrap.setBackground(hero);
        LinearLayout heroContent = column();
        heroContent.setPadding(dp(20), dp(18), dp(20), dp(42));
        TextView title = TravelUi.heading(this, "旅行地点", 28);
        title.setTextColor(TravelUi.WHITE);
        LinearLayout titleRow = row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(TravelUi.backButton(this, true, this::finish));
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        heroContent.addView(titleRow);
        LinearLayout nav = row();
        nav.setPadding(dp(4), dp(4), dp(4), dp(4));
        searchButton = action("地点搜索", this::showSearch);
        savedButton = action("我的地图标记点", () -> {
            // A user switch to the saved list starts at its top;
            // only the recreation reload restores the anchor (#701).
            listAnchor = PlacesListAnchor.none();
            loadSaved();
        });
        weight(nav, searchButton); weight(nav, savedButton);
        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-1, -2);
        navParams.topMargin = dp(14);
        heroContent.addView(TravelUi.glassWrap(this, null, nav, 22), navParams);
        heroWrap.addView(heroContent, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1, -2);
        heroParams.setMargins(dp(16), dp(12), dp(16), 0);
        page.addView(heroWrap, heroParams);

        // Glass search panel pressed over the hero's lower edge.
        controls = column();
        controls.setPadding(dp(16), dp(14), dp(16), dp(16));
        city = new EditText(this);
        city.setSingleLine(true);
        city.setHint("城市，如杭州");
        city.setText(pageState.city);
        city.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        styleInput(city);
        controls.addView(city, spaced(10));
        keyword = new EditText(this);
        keyword.setSingleLine(true);
        keyword.setHint("关键词，可留空按分类查询");
        keyword.setText(pageState.keyword);
        keyword.setFilters(new InputFilter[]{new InputFilter.LengthFilter(50)});
        styleInput(keyword);
        controls.addView(keyword, spaced(10));
        suggestions = buildSuggestions();
        suggestions.setVisibility(View.GONE);
        controls.addView(suggestions, spaced(10));
        keyword.setOnFocusChangeListener((v, focused) -> {
            if (focused) refreshSuggestions();
            suggestions.setVisibility(focused ? View.VISIBLE : View.GONE);
        });
        keyword.setOnClickListener(v -> {
            refreshSuggestions();
            suggestions.setVisibility(View.VISIBLE);
        });
        LinearLayout tabs = row();
        PoiSearch.Category[] categories = PoiSearch.Category.values();
        categoryButtons = new Button[categories.length];
        for (int i = 0; i < categories.length; i++) {
            PoiSearch.Category option = categories[i];
            categoryButtons[i] = action(option.label, () -> { category = option; search(); });
            categoryButtons[i].setCompoundDrawablesWithIntrinsicBounds(
                categoryIcon(option), 0, 0, 0);
            categoryButtons[i].setCompoundDrawablePadding(dp(6));
            weight(tabs, categoryButtons[i]);
        }
        controls.addView(tabs, spaced(12));
        Button searchNow = action("搜索当前分类", this::search);
        TravelUi.soften(this, searchNow, 0xe60a6e7e, TravelUi.WHITE, 20);
        searchNow.setTextSize(15);
        searchNow.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        controls.addView(searchNow, spaced(12));
        controlsWrap = TravelUi.glassWrap(this, null, controls, 26);
        LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(-1, -2);
        controlsParams.setMargins(dp(28), -dp(28), dp(28), 0);
        page.addView(controlsWrap, controlsParams);

        status = text("", 13, true);
        status.setTextColor(TravelUi.SECONDARY);
        status.setLetterSpacing(.08f);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.setMargins(dp(22), dp(16), dp(22), dp(10));
        page.addView(status, statusParams);

        LinearLayout actions = row();
        mapButton = action("在地图上查看当前列表", () -> showMap(new ArrayList<>(displayed), true));
        TravelUi.soften(this, mapButton, 0xe60a6e7e, TravelUi.WHITE, 20);
        mapButton.setTextSize(14);
        mapButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        weight(actions, mapButton);
        itineraryButton = action("从当前列表选地点排行程", () -> {
            // Belt and braces beside the disabled state: never open
            // the planner on the cleared list mid-search (#246), and
            // never pass a failed search off as an empty result
            // (#487); only a successful settle may open it.
            if (!pageState.plannerEntryEnabled()) {
                if (pageState.queryFailed())
                    notice("搜索未成功", "先重试搜索，拿到地点结果后再排行程。");
                else
                    notice("正在搜索", "等这次结果出来，再从当前列表选地点排行程。");
                return;
            }
            ArrayList<String> names = new ArrayList<>(), ids = new ArrayList<>();
            ArrayList<String> addresses = new ArrayList<>();
            List<ItineraryRoute.Stop> stops = new ArrayList<>();
            for (Place place : displayed) {
                names.add(place.name);
                ids.add(place.id);
                // Display-only detail (#816): a custom marker's
                // note distinguishes same-name rows locally;
                // name/ID/coordinates sent on are untouched.
                addresses.add(PinLabels.plannerDetail(MapPinCodec.isLocalMarker(place),
                    place.description, place.address,
                    place.latitude, place.longitude));
                ItineraryRoute.Stop stop = place.routeStop();
                if (stop != null) stops.add(stop);
            }
            ItineraryActivity.chooseFrom(this, names, ids, addresses, stops, pickerSelection);
        });
        itineraryButton.setTextSize(14);
        weight(actions, itineraryButton);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.setMargins(dp(16), 0, dp(16), dp(12));
        page.addView(actions, actionsParams);

        ScrollView scroll = new ScrollView(this);
        resultsScroll = scroll;
        scroll.setPadding(dp(16), 0, dp(16), dp(16));
        scroll.setClipToPadding(false);
        scroll.setNestedScrollingEnabled(true);
        results = column();
        scroll.addView(results);
        page.addView(scroll, new LinearLayout.LayoutParams(
            -1, compactHeight ? dp(300) : 0, 1));
        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        pageScroll.setClipToPadding(false);
        if (compactHeight)
            pageScroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        setContentView(compactHeight ? pageScroll : page);
        // Chrome rises top-to-bottom; result cards stagger in render().
        TravelUi.reveal(heroWrap);
        TravelUi.reveal(controlsWrap, TravelUi.STAGGER_STEP_MS);
        TravelUi.reveal(status, 2 * TravelUi.STAGGER_STEP_MS);
        TravelUi.reveal(actions, 3 * TravelUi.STAGGER_STEP_MS);
        // Reload under the last submitted conditions; never fall back to
        // an empty-keyword search just because the page was recreated,
        // and never submit box text the user only drafted (issue #166):
        // the boxes above show the draft, recreation re-runs the
        // committed query without recording it in recent searches again.
        if (pageState.saved) loadSaved();
        else if (state != null) searchCommitted(false);
        else search();
        // Reopen the detail rotation interrupted (#689), over the
        // reloading list; its data travelled in the saved state,
        // so it does not wait for the list outcome.
        if (restoredDetail != null) details(restoredDetail);
        else if (detailUnavailable)
            notice("地点详情无法恢复",
                "转屏前的地点详情已不可用，已回到地点列表。");
    }

    @Override protected void onResume() {
        super.onResume();
        // Show any save outcome held while no list page was in front
        // (#497); a failure dialog needs a resumed page.
        if (accountId != null) SAVE_MAILBOX.attach(saveListener);
    }

    @Override protected void onPause() {
        SAVE_MAILBOX.detach(saveListener);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        if (city != null && keyword != null && pageState != null) {
            // Box text is saved as a draft, apart from the committed
            // query, so recreation cannot mistake one for the other.
            out.putString(STATE_CITY, city.getText().toString());
            out.putString(STATE_KEYWORD, keyword.getText().toString());
            out.putString(STATE_CATEGORY, category.name());
            out.putString(STATE_COMMITTED_CITY, pageState.committedCity);
            out.putString(STATE_COMMITTED_KEYWORD, pageState.committedKeyword);
            out.putString(STATE_COMMITTED_CATEGORY, pageState.committedCategory);
            out.putBoolean(STATE_SAVED, saved);
        }
        captureVisibleListAnchor();
        out.putString(STATE_LIST_ANCHOR_ID, listAnchor.placeId);
        out.putInt(STATE_LIST_ANCHOR_INDEX, listAnchor.index);
        out.putInt(STATE_LIST_ANCHOR_OFFSET, listAnchor.offset);
        out.putStringArrayList(STATE_PICKER_SELECTION, new ArrayList<>(pickerSelection));
        if (openDetail != null) {
            try {
                out.putString(STATE_DETAIL_PLACE, openDetail.json().toString());
            } catch (Exception unserializable) {
                // Empty marker: recreation explains the fallback
                // instead of silently dropping the detail (#689).
                out.putString(STATE_DETAIL_PLACE, "");
            }
        }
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
                    // This dispatch is the committed query's first
                    // real submission — it was blocked, not sent,
                    // before consent — so it earns its recent-search
                    // entry here (#429). runSearch still records
                    // only after key/consent/city checks pass (#332).
                    searchCommitted(true);
                }).show();
    }

    private void selectScreen(boolean showSaved) {
        saved = showSaved;
        controlsWrap.setVisibility(showSaved ? View.GONE : View.VISIBLE);
        searchButton.setEnabled(showSaved);
        savedButton.setEnabled(!showSaved);
        styleSegment(searchButton, !showSaved);
        styleSegment(savedButton, showSaved);
        PoiSearch.Category[] categories = PoiSearch.Category.values();
        for (int i = 0; i < categories.length; i++) {
            boolean selected = categories[i] == category;
            categoryButtons[i].setEnabled(!selected);
            if (selected) {
                TravelUi.soften(this, categoryButtons[i], 0xe60a6e7e, TravelUi.WHITE, 18);
            } else {
                glassButton(categoryButtons[i], 18, TravelUi.INK);
            }
            categoryButtons[i].setCompoundDrawableTintList(
                ColorStateList.valueOf(selected ? TravelUi.WHITE : TravelUi.BLUE));
            categoryButtons[i].setTextSize(14);
            categoryButtons[i].setTypeface(Typeface.DEFAULT,
                selected ? Typeface.BOLD : Typeface.NORMAL);
            categoryButtons[i].setMinHeight(dp(42));
        }
    }

    private void styleSegment(Button button, boolean active) {
        if (active) glassButton(button, 18, TravelUi.BLUE);
        else TravelUi.soften(this, button, 0x00ffffff, TravelUi.WHITE, 18);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        button.setMinHeight(dp(42));
    }

    /** Tab navigation never submits the draft or changes recent searches. */
    private void showSearch() {
        listAnchor = PlacesListAnchor.none();
        SearchResults previous = completedSearch;
        if (previous == null || !AmapGate.hasConfiguredKey(this) || !sdkConsent()) {
            // Cold entry from saved marks, or the confirmed search never settled.
            searchCommitted(false);
            return;
        }
        selectScreen(false);
        render(previous.places(), previous.title(), newRevision());
    }

    /** User-triggered search: the box text is confirmed and committed. */
    private void search() {
        // A fresh user search starts at its own top; the browsing
        // anchor only serves the recreation reload (#701).
        listAnchor = PlacesListAnchor.none();
        // strip(), not trim(): a city/keyword of only full-width
        // spaces (U+3000) is invisible blank and must take the same
        // path as ASCII blank (#717, as in #683).
        String wantedCity = city.getText().toString().strip();
        String words = keyword.getText().toString().strip();
        pageState.commit(wantedCity, words, category.name());
        runSearch(wantedCity, words, category, true);
    }

    /**
     * Run the committed query only: tab return without results, recreation,
     * consent and failure retry all resume the last submitted
     * search. The draft in the boxes is neither submitted nor written
     * to recent searches. Category selection always searches
     * immediately, so it is never a draft; align the selected tab with
     * the committed category.
     *
     * <p>{@code recordHistory} is true only for the consent dispatch
     * (#429): that query was committed but never sent while consent
     * was missing, so sending it now is its first submission and it
     * belongs in recent searches. Recreation and retry re-send an
     * already-dispatched query and must not record it again.
     */
    private void searchCommitted(boolean recordHistory) {
        try { category = PoiSearch.Category.valueOf(pageState.committedCategory); }
        catch (IllegalArgumentException ignored) { /* keep the restored tab */ }
        runSearch(pageState.committedCity, pageState.committedKeyword, category, recordHistory);
    }

    private void runSearch(String rawCity, String rawWords,
                           PoiSearch.Category wantedCategory, boolean recordHistory) {
        // A committed query restored from saved state may still
        // carry full-width blank (#717): normalise here too, so an
        // all-blank city is rejected below and a blank keyword
        // searches by category without a history entry.
        final String wantedCity = rawCity.strip();
        final String words = rawWords.strip();
        completedSearch = null;
        selectScreen(false);
        int token = newRevision();
        if (suggestions != null) suggestions.setVisibility(View.GONE);
        if (!AmapGate.hasConfiguredKey(this)) {
            status.setText("高德地点搜索未配置。");
            settleQuery(token, false);
            return;
        }
        if (!sdkConsent()) {
            status.setText("启用高德后才能搜索真实地点。");
            results.addView(GlassDetails.emptyCard(this, "", "搜索会发送您输入的城市和关键词。",
                    "启用高德搜索", v -> askSearchConsent()), cardParams());
            settleQuery(token, false);
            return;
        }
        if (wantedCity.isEmpty()) {
            status.setText("请输入城市");
            settleQuery(token, false);
            return;
        }
        // Only a search that passed every local check and is about to
        // be submitted earns a recent-search entry (#332): an empty
        // city / missing key / missing consent never sent a request.
        if (recordHistory && !words.isEmpty()) recordSearch(wantedCity, words, wantedCategory);
        status.setText("正在搜索高德地点…");
        results.addView(GlassDetails.skeletonCard(this, "正在搜索高德地点…"), cardParams());
        results.addView(GlassDetails.skeletonCard(this, "正在搜索高德地点…"), cardParams());
        query = work.submitSearch(() -> {
            try {
                List<Place> places = PoiSearch.live(getApplicationContext(), wantedCategory, wantedCity, words);
                deliver(token, () -> {
                    String title = "高德搜索：" + wantedCity + " · " + wantedCategory.label;
                    completedSearch = new SearchResults(List.copyOf(places), title);
                    render(places, title, token);
                });
            } catch (com.amap.api.services.core.AMapException error) {
                deliver(token, () -> searchFailed("高德搜索失败（错误码 " + error.getErrorCode() + "）。", token));
            } catch (Exception | LinkageError error) {
                deliver(token, () -> searchFailed("无法读取高德搜索结果。请检查网络或配置。", token));
            }
        });
    }

    private void searchFailed(String reason, int token) {
        // Explicit failure (#487): the planner entry stays disabled
        // until a retry succeeds, instead of opening on the empty
        // list as if the search had found no matching places.
        settleQuery(token, false);
        results.removeAllViews();
        status.setText(reason);
        results.addView(GlassDetails.emptyCard(this, "", "本次没有拿到地点结果。",
                "重试搜索", v -> searchCommitted(false)), cardParams());
    }

    private int newRevision() {
        if (query != null) query.cancel(true);
        displayed.clear();
        resultRowViews.clear();
        results.removeAllViews();
        mapButton.setEnabled(false);
        int token = pageState.beginQuery();
        // The list is cleared while results load: the planner entry
        // must not open on zero candidates and claim there are no
        // places to pick (#246). Only a successful settle
        // re-enables it; a failure keeps it disabled (#487).
        itineraryButton.setEnabled(pageState.plannerEntryEnabled());
        return token;
    }

    /**
     * The current query settled. Only a successful settle (results
     * rendered, even zero of them) re-enables the planner entry; a
     * failure keeps it disabled until a retry succeeds (#487).
     */
    private void settleQuery(int token, boolean success) {
        pageState.finishQuery(token, success);
        itineraryButton.setEnabled(pageState.plannerEntryEnabled());
    }

    private void deliver(int token, Runnable action) {
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed() && pageState.accepts(token)) action.run(); });
    }

    private void loadSaved() {
        selectScreen(true);
        int token = newRevision();
        status.setText("正在读取本账号标记点…");
        results.addView(GlassDetails.skeletonCard(this, "正在读取本账号标记点…"), cardParams());
        results.addView(GlassDetails.skeletonCard(this, "正在读取本账号标记点…"), cardParams());
        database.submit(() -> {
            try {
                List<Place> marks = store.list();
                deliver(token, () -> render(marks, "我的地图标记点 · 本账号", token));
            } catch (Exception e) {
                deliver(token, () -> savedLoadFailed(token));
            }
        });
    }

    private void savedLoadFailed(int token) {
        settleQuery(token, false);
        // End the loading state like searchFailed() does: without this the
        // two skeleton cards stayed under the failure status, and the
        // selected saved tab is disabled, so there was no in-place retry
        // (#194). Retrying re-reads the local marks on this screen.
        results.removeAllViews();
        status.setText("无法读取本账号标记点。");
        results.addView(GlassDetails.emptyCard(this, "", "本次没有读到本账号标记点。",
                "重试读取", v -> loadSaved()), cardParams());
    }

    private void render(List<Place> places, String title, int token) {
        settleQuery(token, true);
        // Drop the loading skeletons search()/loadSaved() put in results;
        // without this they stayed stacked above the real cards.
        results.removeAllViews();
        displayed.addAll(places);
        status.setText(title + " · " + places.size() + " 条");
        mapButton.setEnabled(places.stream().anyMatch(Place::hasCoordinates));
        if (places.isEmpty()) {
            // Glass empty state; original message kept, with one way forward.
            LinearLayout empty = saved
                ? GlassDetails.emptyCard(this, "西湖",
                    "还没有标记点，可从地点详情保存。", "去搜索地点", v -> showSearch())
                : GlassDetails.emptyCard(this, pageState.committedKeyword,
                    "没有匹配地点。", "换个关键词", v -> keyword.requestFocus());
            results.addView(empty, cardParams());
        }
        for (Place place : places) {
            LinearLayout entry = TravelUi.card(this);
            entry.setPadding(0, 0, 0, dp(16));
            entry.setClipToOutline(true);
            // 自绘矢量封面（无外部版权素材），按地点名/分类选景；玻璃场景签压图采样封面。
            entry.addView(GlassDetails.coverWithGlassChip(this, place.name, place.category, 76, 24, true));
            LinearLayout content = column();
            content.setPadding(dp(18), dp(14), dp(18), 0);
            entry.addView(content);
            entry.setClickable(true);
            entry.setFocusable(true);
            entry.setForeground(new RippleDrawable(ColorStateList.valueOf(0x190a6e7e), null,
                TravelUi.fill(TravelUi.WHITE, dp(24))));
            entry.setOnClickListener(v -> details(place));
            LinearLayout head = row();
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(place.name, 17, true);
            head.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            head.addView(chip(place.category));
            if (saved) {
                LinearLayout.LayoutParams savedParams = new LinearLayout.LayoutParams(-2, -2);
                savedParams.leftMargin = dp(6);
                head.addView(chip("已保存"), savedParams);

            }
            content.addView(head);
            TextView address = text(field(place.address, "地址未提供"), 13, false);
            address.setTextColor(TravelUi.SECONDARY);
            LinearLayout.LayoutParams addressParams = new LinearLayout.LayoutParams(-1, -2);
            addressParams.topMargin = dp(6);
            content.addView(address, addressParams);
            results.addView(entry, cardParams());
            resultRowViews.add(entry);
        }
        TravelUi.enterStagger(results);
        restoreListAnchor();
    }

    /**
     * Anchor the place being browsed at save time (#701), so
     * rotation without opening a detail restores this
     * neighbourhood instead of the list top. An existing anchor
     * (restored but not yet consumed) is never overwritten by
     * the not-yet-scrolled viewport, and an unrendered list has
     * no visible row to capture.
     */
    private void captureVisibleListAnchor() {
        if (listAnchor.isActive() || resultRowViews.isEmpty()
                || resultsScroll == null) return;
        int[] bottoms = new int[resultRowViews.size()];
        for (int i = 0; i < bottoms.length; i++)
            bottoms[i] = resultRowViews.get(i).getBottom();
        int index = PlacesListAnchor.visibleIndex(bottoms,
            resultsScroll.getScrollY());
        if (index < 0 || index >= displayed.size()) return;
        listAnchor = PlacesListAnchor.of(displayed.get(index).id, index,
            resultRowViews.get(index).getTop()
                - resultsScroll.getScrollY());
    }

    /**
     * Scroll the reloaded list back to the browsed place (#701),
     * found by id so a changed list still lands on it or its
     * nearest surviving neighbour. Consumed only once the posted
     * scroll actually applies, so a second rotation in the post
     * window hands the anchor on untouched (notes #681).
     */
    private void restoreListAnchor() {
        if (!listAnchor.isActive() || resultsScroll == null) return;
        final PlacesListAnchor pending = listAnchor;
        List<String> ids = new ArrayList<>();
        for (Place place : displayed) ids.add(place.id);
        int target = pending.resolveIndex(ids);
        if (target < 0 || target >= resultRowViews.size()) {
            listAnchor = PlacesListAnchor.none();
            return;
        }
        View row = resultRowViews.get(target);
        int offset = pending.offset;
        resultsScroll.post(() -> {
            if (listAnchor == pending)
                listAnchor = PlacesListAnchor.none();
            resultsScroll.scrollTo(0,
                Math.max(0, row.getTop() - offset));
        });
    }

    private void details(Place place) {
        openDetail = place;
        photoQuery = null;
        LinearLayout detail = column();
        detail.setPadding(dp(20), dp(10), dp(20), dp(12));
        TextView source = text(MapPinCodec.sourceLabel(place), 13, true);
        source.setTextColor(TravelUi.SECONDARY);
        detail.addView(source);
        if (!place.photos.isEmpty()) {
            ImageView image = new ImageView(this);
            // Not yet the place's photo: only a decoded bitmap earns
            // that description and the 高德 source line (#243).
            image.setContentDescription("正在加载照片");
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            detail.addView(image, new LinearLayout.LayoutParams(-1, dp(144)));
            TextView photoSource = text("正在加载照片…", 13, false);
            photoSource.setTextColor(TravelUi.SECONDARY);
            detail.addView(photoSource);
            photoQuery = loadPhoto(place, image, photoSource);
        }
        detail.addView(detailLine("简介：" + field(place.description, "未提供")));
        detail.addView(detailLine("地址：" + field(place.address, "未提供")));
        detail.addView(detailLine("类型：" + field(place.type, "未提供")));
        detail.addView(detailLine("开放时间：" + field(place.hours, "未提供")));
        String costLabel = place.category.equals("景点") ? "门票：" :
                (place.category.equals("餐饮") ? "参考人均：" : "参考价格：");
        detail.addView(detailLine(costLabel + field(place.cost, "未提供")));
        if (place.category.equals("景点"))
            detail.addView(detailLine("建议游览时长：" + field(place.duration, "未提供")));
        TextView coordinates = text(place.hasCoordinates() ? "坐标为高德 GCJ-02" : "该地点未提供可用坐标。", 13, false);
        coordinates.setTextColor(TravelUi.SECONDARY);
        LinearLayout.LayoutParams coordinateParams = new LinearLayout.LayoutParams(-1, -2);
        coordinateParams.topMargin = dp(10);
        detail.addView(coordinates, coordinateParams);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(detail);
        AlertDialog alert = new AlertDialog.Builder(this).setTitle(place.name).setView(scroll)
                .setNegativeButton("关闭", null)
                .setNeutralButton("地图定位", null)
                .setPositiveButton("保存标记点", null).create();
        // Closing the detail abandons its photo: cancel a still-queued
        // download instead of letting it run for a dialog nobody sees.
        Future<?> openedPhoto = photoQuery;
        alert.setOnDismissListener(d -> {
            if (openedPhoto != null) openedPhoto.cancel(true);
            if (openDetailAlert == alert) {
                openDetailAlert = null;
                openDetailConfirm = null;
                openDetailBody = null;
            }
            // A user close stays closed across recreation; the
            // dismiss caused by rotation itself must not clear
            // the detail being restored (#689).
            if (!isChangingConfigurations() && openDetail == place)
                openDetail = null;
        });
        alert.setOnShowListener(d -> {
            Button locate = alert.getButton(AlertDialog.BUTTON_NEUTRAL);
            locate.setEnabled(place.hasCoordinates());
            locate.setOnClickListener(v -> showMap(java.util.Collections.singletonList(place)));
            Button confirm = alert.getButton(AlertDialog.BUTTON_POSITIVE);
            openDetailAlert = alert;
            openDetailConfirm = confirm;
            openDetailBody = detail;
            // A save of this place submitted before rotation may
            // still be settling (#696): the restored detail keeps
            // showing saving and offers no second write; the
            // original outcome updates this button when it lands.
            // Other places are unaffected.
            boolean saving = SAVE_MAILBOX.inFlight(accountId, place.id);
            if (saving) confirm.setText("保存中…");
            confirm.setEnabled(!saved && place.hasCoordinates() && !saving);
            confirm.setOnClickListener(v -> {
                if (SAVE_MAILBOX.inFlight(accountId, place.id)) return;
                confirm.setEnabled(false);
                confirm.setText("保存中…");
                savePlaceMark(place, alert, confirm, detail);
            });
        });
        alert.show();
    }

    /**
     * One user-confirmed save of {@code place} as a mark. With the
     * detail still showing, the result lands in the detail as
     * before; once the detail is closed or the page recreated, the
     * outcome is published to the list/restored page instead of
     * being written only into a closed dialog (#497). Closing the
     * detail never cancels this accepted save.
     */
    private void savePlaceMark(Place place, AlertDialog alert,
                               Button confirm, LinearLayout detail) {
        SAVE_MAILBOX.begin(accountId, place.id);
        database.submit(() -> {
            boolean success = false;
            boolean inserted = false;
            try {
                inserted = store.save(place);
                success = true;
            } catch (Exception failed) {
                // Reported below; the mark was not written.
            }
            boolean savedOk = success;
            boolean wasInserted = inserted;
            runOnUiThread(() -> {
                if (alert != null && alert.isShowing()
                        && !isFinishing() && !isDestroyed()) {
                    SAVE_MAILBOX.settle(accountId, place.id);
                    if (savedOk) {
                        confirm.setText(wasInserted ? "已保存" : "已存在");
                        detail.addView(detailLine(wasInserted
                            ? "已加入本账号标记点。"
                            : "此地点已在本账号的标记点中。"));
                    } else {
                        confirm.setText("保存标记点");
                        confirm.setEnabled(true);
                        detail.addView(detailLine("保存失败，请重试。"));
                    }
                    return;
                }
                SAVE_MAILBOX.publish(new PlaceSaveMailbox.Outcome<>(
                    accountId, place, place.name, savedOk, wasInserted,
                    place.id));
            });
        });
    }

    /**
     * A settled save reaches the list/restored page (#497):
     * success is named and a showing saved list refreshes; failure
     * says the mark was not written and offers retrying the same
     * place, only on the user's tap.
     */
    private boolean handlePlaceSaveOutcome(
            PlaceSaveMailbox.Outcome<Place> outcome) {
        if (accountId == null || !accountId.equals(outcome.account))
            return false;
        if (status == null || isFinishing() || isDestroyed()) return false;
        // The same place's detail is open (restored by rotation
        // while the save settled, #696): its button and result
        // line are the feedback the user is looking at, so update
        // them here -- saved on success, retryable on failure --
        // instead of leaving 「保存中…」/unsaved over a list status
        // they cannot see. A failure handled in the detail needs
        // no second retry dialog over it.
        boolean detailUpdated = openDetail != null
            && outcome.placeId != null
            && outcome.placeId.equals(openDetail.id)
            && openDetailAlert != null && openDetailAlert.isShowing()
            && openDetailConfirm != null && openDetailBody != null;
        if (outcome.success) {
            status.setText(outcome.inserted
                ? "已保存标记点：" + outcome.placeName
                : "此地点已在本账号的标记点中：" + outcome.placeName);
            if (detailUpdated) {
                openDetailConfirm.setText(outcome.inserted ? "已保存" : "已存在");
                openDetailConfirm.setEnabled(false);
                openDetailBody.addView(detailLine(outcome.inserted
                    ? "已加入本账号标记点。"
                    : "此地点已在本账号的标记点中。"));
            }
            if (saved) loadSaved();
        } else {
            status.setText("保存标记点失败：" + outcome.placeName);
            if (detailUpdated) {
                openDetailConfirm.setText("保存标记点");
                openDetailConfirm.setEnabled(
                    !saved && openDetail.hasCoordinates());
                openDetailBody.addView(detailLine("保存失败，请重试。"));
            } else {
                new AlertDialog.Builder(this)
                    .setTitle("保存标记点失败")
                    .setMessage("「" + outcome.placeName
                        + "」没有加入本账号标记点。可重试保存同一地点。")
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("重试保存", (d, w) ->
                        savePlaceMark(outcome.payload, null, null, null))
                    .show();
            }
        }
        return true;
    }

    private Future<?> loadPhoto(Place place, ImageView view, TextView photoSource) {
        if (isFinishing() || isDestroyed()) return null;
        // Candidates are tried in order under the same source,
        // timeout, and size limits (#454): a dead first photo falls
        // through to the next compliant one the search carried.
        // Only when every candidate fails (404, non-image, oversize,
        // undecodable, I/O error) is the blank frame and source
        // claim dropped and the photo called unavailable (#243).
        Runnable unavailable = () -> runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            view.setImageBitmap(null);
            view.setVisibility(View.GONE);
            view.setContentDescription(null);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            photoSource.setText("照片暂不可用");
        });
        return work.submitPhoto(() -> {
            for (String candidate : place.photos) {
                // Closing the detail cancels this task: stop instead
                // of downloading further candidates nobody will see.
                if (Thread.currentThread().isInterrupted()) return;
                HttpsURLConnection connection = null;
                try {
                    connection = (HttpsURLConnection) new URL(candidate).openConnection();
                    connection.setConnectTimeout(4000);
                    connection.setReadTimeout(4000);
                    connection.setInstanceFollowRedirects(false);
                    if (PlacePhotoOutcome.ofResponse(connection.getResponseCode(),
                            connection.getContentType()) != PlacePhotoOutcome.LOADABLE)
                        continue;
                    byte[] photo;
                    try (InputStream stream = connection.getInputStream();
                            ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[4096];
                        boolean oversize = false;
                        for (int n; (n = stream.read(buf)) != -1;) {
                            if (out.size() + n > PlacePhotoOutcome.MAX_BYTES) {
                                oversize = true;
                                break;
                            }
                            out.write(buf, 0, n);
                        }
                        if (oversize) continue;
                        photo = out.toByteArray();
                    }
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(photo, 0, photo.length, opts);
                    if (PlacePhotoOutcome.ofDecoded(photo.length,
                            opts.outWidth > 0 && opts.outHeight > 0)
                            != PlacePhotoOutcome.SHOW)
                        continue;
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = 1;
                    while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 800) opts.inSampleSize *= 2;
                    Bitmap bitmap = BitmapFactory.decodeByteArray(photo, 0, photo.length, opts);
                    if (bitmap == null) continue;
                    // Respect the JPEG orientation tag (#690): a
                    // portrait shot stored as landscape pixels
                    // with Orientation=6 showed sideways. The
                    // shared helper leaves untagged/unreadable
                    // images as decoded.
                    Bitmap oriented = OrientedBitmap.fromJpeg(bitmap,
                        new ByteArrayInputStream(photo));
                    if (Thread.currentThread().isInterrupted()) {
                        oriented.recycle();
                        return;
                    }
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) {
                            oriented.recycle();
                            return;
                        }
                        view.setImageBitmap(oriented);
                        view.setContentDescription(place.name + "照片");
                        photoSource.setText("照片来源：高德");
                    });
                    return;
                } catch (Exception ignored) {
                    // This candidate failed; try the next one.
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
            if (!Thread.currentThread().isInterrupted()) unavailable.run();
        });
    }

    private void showMap(List<Place> places, boolean currentList) {
        // The saved list can hold every place the account ever
        // saved (#812): hand the map page only the account selector
        // and let it read the same saved set itself, instead of
        // carrying every name/id/label through the launch extras.
        // A single place or a bounded search result still travels
        // directly, exactly as before.
        if (currentList && saved) {
            for (Place place : places) {
                if (place != null && place.hasCoordinates()) {
                    startActivity(PlacesMapActivity.savedListIntent(this, accountId));
                    return;
                }
            }
            return;
        }
        Intent map = PlacesMapActivity.intent(this, places);
        if (map != null) startActivity(map);
    }

    private void showMap(List<Place> places) { showMap(places, false); }

    /** Built-in hot words, each with the category it means (#716). */
    private enum HotWord {
        WEST_LAKE("西湖", PoiSearch.Category.SIGHT),
        LINGYIN("灵隐寺", PoiSearch.Category.SIGHT),
        LONGJING_TEA("龙井茶", PoiSearch.Category.FOOD),
        HANGBANG("杭帮菜", PoiSearch.Category.FOOD);
        final String label;
        final PoiSearch.Category category;
        HotWord(String label, PoiSearch.Category category) {
            this.label = label;
            this.category = category;
        }
    }

    /** Glass suggestion panel shown while the keyword box is focused. */
    private LinearLayout buildSuggestions() {
        LinearLayout panel = column();
        panel.setBackground(TravelUi.glass(this, 18));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        return panel;
    }

    private void refreshSuggestions() {
        if (suggestions == null) return;
        suggestions.removeAllViews();
        suggestions.addView(suggestionLabel("热门分类"));
        LinearLayout categories = row();
        for (PoiSearch.Category option : PoiSearch.Category.values()) {
            Button chip = suggestionChip(option.label, () -> { category = option; search(); });
            chip.setCompoundDrawablesWithIntrinsicBounds(categoryIcon(option), 0, 0, 0);
            chip.setCompoundDrawableTintList(ColorStateList.valueOf(TravelUi.BLUE));
            chip.setCompoundDrawablePadding(dp(5));
            weight(categories, chip);
        }
        LinearLayout.LayoutParams categoriesSpace = new LinearLayout.LayoutParams(-1, -2);
        categoriesSpace.topMargin = dp(8);
        suggestions.addView(categories, categoriesSpace);
        suggestions.addView(suggestionLabel("热门搜索"), spaced(12));
        LinearLayout hot = row();
        for (HotWord word : HotWord.values()) {
            // A built-in shortcut carries its own intended category
            // (#716): tapping the cuisine 「杭帮菜」 from the default
            // 景点 tab must search 餐饮, not submit the word under
            // whatever tab happens to be selected. Selecting it
            // here also redraws the tabs via runSearch/selectScreen.
            Button chip = suggestionChip(word.label, () -> {
                keyword.setText(word.label);
                category = word.category;
                search();
            });
            weight(hot, chip);
        }
        LinearLayout.LayoutParams hotSpace = new LinearLayout.LayoutParams(-1, -2);
        hotSpace.topMargin = dp(8);
        suggestions.addView(hot, hotSpace);
        LinearLayout historyHead = row();
        historyHead.setGravity(Gravity.CENTER_VERTICAL);
        historyHead.addView(suggestionLabel("最近搜索"), new LinearLayout.LayoutParams(0, -2, 1));
        List<SearchHistory.Entry> history = readSearchHistory();
        if (!history.isEmpty()) {
            Button clear = suggestionChip("清除", () -> {
                getSharedPreferences(SEARCH_PREFS, MODE_PRIVATE).edit()
                    .remove(SEARCH_HISTORY).apply();
                refreshSuggestions();
            });
            historyHead.addView(clear);
        }
        suggestions.addView(historyHead, spaced(12));
        if (history.isEmpty()) {
            TextView none = text("暂无搜索历史", 13, false);
            none.setTextColor(TravelUi.SECONDARY);
            none.setPadding(0, dp(6), 0, 0);
            suggestions.addView(none);
        } else {
            // Two per row: an entry names its city and category
            // (#723), so the same keyword searched elsewhere reads
            // differently before it is tapped.
            LinearLayout line = null;
            for (int i = 0; i < history.size(); i++) {
                if (i % 2 == 0) {
                    line = row();
                    LinearLayout.LayoutParams lineSpace = new LinearLayout.LayoutParams(-1, -2);
                    lineSpace.topMargin = dp(8);
                    suggestions.addView(line, lineSpace);
                }
                SearchHistory.Entry entry = history.get(i);
                weight(line, suggestionChip(recentLabel(entry),
                    () -> restoreRecentSearch(entry)));
            }
        }
    }

    private TextView suggestionLabel(String label) {
        TextView view = text(label, 13, true);
        view.setTextColor(TravelUi.SECONDARY);
        view.setLetterSpacing(.08f);
        return view;
    }

    /** Leading category icon (#62); the text label stays beside it. */
    private static int categoryIcon(PoiSearch.Category category) {
        switch (category) {
            case FOOD: return R.drawable.ico_food;
            case HOTEL: return R.drawable.ico_hotel;
            default: return R.drawable.ico_sight;
        }
    }

    private Button suggestionChip(String label, Runnable task) {
        Button chip = action(label, task);
        chip.setTextSize(13);
        chip.setMinHeight(dp(38));
        chip.setPadding(dp(10), dp(2), dp(10), dp(2));
        return chip;
    }

    /**
     * Tapping a recent search re-runs that search (#723): city,
     * category and keyword all come back before searching, instead
     * of sending the keyword under the currently selected city and
     * category. A legacy keyword-only entry (written before the
     * whole search was recorded) only fills the keyword box and
     * says so; it never fires a search under unknown conditions.
     */
    private void restoreRecentSearch(SearchHistory.Entry entry) {
        if (entry.complete()) {
            try {
                category = PoiSearch.Category.valueOf(entry.category);
            } catch (IllegalArgumentException unknownCategory) {
                fillKeywordOnly(entry);
                return;
            }
            city.setText(entry.city);
            keyword.setText(entry.keyword);
            search();
        } else {
            fillKeywordOnly(entry);
        }
    }

    private void fillKeywordOnly(SearchHistory.Entry entry) {
        keyword.setText(entry.keyword);
        keyword.setSelection(keyword.getText().length());
        status.setText("旧记录只有关键词，已填入；确认城市和分类后再搜索。");
    }

    private String recentLabel(SearchHistory.Entry entry) {
        if (entry.complete()) {
            try {
                return entry.label(
                    PoiSearch.Category.valueOf(entry.category).label);
            } catch (IllegalArgumentException unknownCategory) {
                // Fall through to the keyword-only label below.
            }
        }
        return entry.keyword + "（仅关键词）";
    }

    /** Most recent 8 searches, newest first, stored only on this device. */
    private List<SearchHistory.Entry> readSearchHistory() {
        String raw = getSharedPreferences(SEARCH_PREFS, MODE_PRIVATE)
            .getString(SEARCH_HISTORY, "");
        return SearchHistory.parse(raw);
    }

    private void recordSearch(String wantedCity, String words,
                              PoiSearch.Category wantedCategory) {
        SearchHistory.Entry entry = new SearchHistory.Entry(
            wantedCity, wantedCategory.name(), words);
        if (!entry.complete()) return;
        List<SearchHistory.Entry> history =
            SearchHistory.record(readSearchHistory(), entry);
        SharedPreferences.Editor editor = getSharedPreferences(SEARCH_PREFS, MODE_PRIVATE).edit();
        editor.putString(SEARCH_HISTORY, SearchHistory.encode(history)).apply();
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
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        glassButton(button, 18, TravelUi.BLUE);
        button.setOnClickListener(v -> task.run());
        return button;
    }
    /** Translucent glass pill with specular edge; ripple kept over the material. */
    private void glassButton(Button button, int radius, int fg) {
        TravelUi.soften(this, button, 0x00ffffff, fg, radius);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x220a6e7e),
            TravelUi.glass(this, radius), TravelUi.glass(this, radius)));
    }
    private void styleInput(EditText input) {
        input.setBackground(TravelUi.glass(this, 16));
        input.setTextSize(15);
        input.setTextColor(TravelUi.INK);
        input.setHintTextColor(TravelUi.SECONDARY);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
    }
    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        return params;
    }
    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        return params;
    }
    private TextView chip(String label) {
        TextView chip = text(label, 12, true);
        chip.setTextColor(TravelUi.BLUE);
        chip.setBackground(TravelUi.glass(this, 12));
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        return chip;
    }
    private TextView detailLine(String value) {
        TextView line = text(value, 15, false);
        line.setPadding(0, dp(8), 0, 0);
        return line;
    }
    private TextView text(String value, int size, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size);
        view.setTextColor(TravelUi.INK);
        if (bold) view.setTypeface(null, Typeface.BOLD); return view;
    }
    private void weight(LinearLayout row, View child) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        params.setMargins(dp(3), 0, dp(3), 0);
        row.addView(child, params);
    }
    private int dp(int px) { return TravelUi.dp(this, px); }

    @Override protected void onDestroy() {
        super.onDestroy();
        // A response still in flight for this instance must not render
        // over the recreated page after a fast rotation.
        if (pageState != null) pageState.invalidate();
        if (query != null) query.cancel(true);
        if (photoQuery != null) photoQuery.cancel(true);
        work.shutdownNow();
        if (store != null) database.submit(store::close);
        database.shutdown();
    }
}
