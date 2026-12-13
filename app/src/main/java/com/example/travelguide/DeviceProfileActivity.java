package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.accounts.ProfileCard;
import com.example.travelguide.itinerary.DeviceItineraryStore;
import com.example.travelguide.itinerary.HistoryDetail;
import com.example.travelguide.itinerary.ItineraryDetailActivity;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.itinerary.ItineraryRouteActivity;
import com.example.travelguide.notes.NotesStore;
import com.example.travelguide.notes.TravelNotesActivity;
import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.places.SavedPlaceLinks;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 我的页: hero cover with a glass profile card over its lower edge, a
 * three-cell overview (history / saved places / notes), then per-record
 * previews of the newest three in each category (issue #64). All data is
 * device-local; no login is required.
 */
public final class DeviceProfileActivity extends Activity {
    private static final int NOTE_SCREEN = 95;
    private final ExecutorService links = Executors.newSingleThreadExecutor();
    private TextView avatarGlyph;
    private ImageView avatarPhoto;
    private TextView profileTitle;
    private TextView profileSubtitle;
    private TextView profileAction;
    private Bitmap shownAvatar;
    private boolean profileUnavailable;
    private final LinearLayout[] previewBodies =
        new LinearLayout[ProfilePreview.Kind.values().length];
    private final String[] expandedIds =
        new String[ProfilePreview.Kind.values().length];
    private TextView historyCount;
    private TextView placesCount;
    private TextView notesCount;
    private final ProfileLaunchGate notesLaunch = new ProfileLaunchGate();
    // One in-flight saved-map open per place (#481): a double tap on
    // the same entry must not queue a second read whose deferred
    // delivery reopens the map after the user presses back.
    private final ProfileLaunchGate savedMapGate = new ProfileLaunchGate();
    // A saved-map (#354) or notebook (#443) read that finishes while
    // this page is paused (user already switched tab) is held until
    // onResume instead of covering the page now in front. Across
    // both entries there is one pending launch (#627): each
    // accepted tap claims the launch order, only the last tap's
    // outcome is restored on resume, and a superseded outcome
    // releases its gate instead of stacking a second page.
    // Synchronous entries claim too (#668), so a direct launch
    // supersedes an earlier async outcome not yet delivered.
    private boolean resumed;
    private final ProfileLaunchGate pendingLaunches = new ProfileLaunchGate();
    // The saved-map launch still being read/deferred (#838): a
    // note's 在地图上查看 already closed the note, so rotating
    // during the read must not lose the jump. Saved only while it
    // is the latest, undelivered claim; the recreated page
    // re-reads and opens it once on resume.
    private String pendingPinId;
    private long pendingPinClaim;
    private String restoredPinId;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Expanded preview rows survive rotation by record id (#261).
        String[] expanded = ProfilePreview.restoreExpanded(
            state == null ? null : state.getStringArray("expandedIds"));
        System.arraycopy(expanded, 0, expandedIds, 0, expandedIds.length);
        restoredPinId = state == null ? null : state.getString("pendingPinId");
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(20), dp(16), dp(20), dp(24));
        body.addView(heroWithProfile());
        body.addView(overview(), spaced(dp(16)));
        body.addView(TravelUi.section(this, "旅行记录"));
        body.addView(previews());
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        View tabs = TravelUi.tabs(this, TravelUi.Tab.ME);
        TravelUi.dock(this, root, tabs);
        setContentView(root);
        TravelUi.enterStagger(body);
        TravelUi.reveal(tabs, 4 * TravelUi.STAGGER_STEP_MS);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArray("expandedIds", expandedIds.clone());
        if (pendingPinId != null
                && pendingLaunches.isLatestLaunch(pendingPinClaim)
                && savedMapGate.inFlight(pendingPinId))
            out.putString("pendingPinId", pendingPinId);
        else if (restoredPinId != null)
            out.putString("pendingPinId", restoredPinId);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        refreshCounts();
        refreshProfile();
        Runnable pending = pendingLaunches.takePendingLaunch();
        if (pending != null) pending.run();
        if (restoredPinId != null) {
            String restoredPin = restoredPinId;
            restoredPinId = null;
            openSavedOnMap(restoredPin);
        }
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    /** Lake-gradient cover (~220dp) with hill colour blocks; glass profile card straddles its foot. */
    private View heroWithProfile() {
        FrameLayout wrap = new FrameLayout(this);
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(roundedHero());
        hero.setClipToOutline(true);
        // 自绘矢量西湖山水封面（无外部版权素材）；玻璃资料卡以 hero 为 backdrop 采样。
        hero.addView(GlassDetails.cover(this, "西湖", "景点", 28, false),
            new FrameLayout.LayoutParams(-1, -1));
        TextView title = TravelUi.heading(this, "我的", 28);
        title.setTextColor(TravelUi.WHITE);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(-2, -2);
        titleParams.setMargins(dp(22), dp(22), 0, 0);
        hero.addView(title, titleParams);
        wrap.addView(hero, new FrameLayout.LayoutParams(-1, dp(220)));

        LinearLayout profile = new LinearLayout(this);
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.setPadding(dp(18), dp(14), dp(14), dp(14));
        // Starts as the signed-out card; refreshProfile() swaps in the real
        // account (issue #60) so a signed-in nickname/avatar is shown and
        // signing out leaves no trace of the previous account.
        FrameLayout avatar = new FrameLayout(this);
        avatarGlyph = TravelUi.text(this, "旅", 22, TravelUi.BLUE, true);
        avatarGlyph.setGravity(Gravity.CENTER);
        avatarGlyph.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, dp(28)));
        avatarGlyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.addView(avatarGlyph, new FrameLayout.LayoutParams(-1, -1));
        avatarPhoto = new ImageView(this);
        avatarPhoto.setContentDescription("账号头像");
        avatarPhoto.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarPhoto.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, dp(28)));
        avatarPhoto.setClipToOutline(true);
        avatarPhoto.setVisibility(View.GONE);
        avatar.addView(avatarPhoto, new FrameLayout.LayoutParams(-1, -1));
        profile.addView(avatar, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout words = TravelUi.column(this);
        words.setPadding(dp(14), 0, dp(10), 0);
        profileTitle = TravelUi.text(this, "未登录", 17, TravelUi.INK, true);
        profileTitle.setMaxLines(1);
        profileTitle.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(profileTitle);
        profileSubtitle = TravelUi.text(this, "行程和游记保存在此设备，无需登录。",
                13, TravelUi.SECONDARY, false);
        profileSubtitle.setPadding(0, dp(3), 0, 0);
        profileSubtitle.setMaxLines(2);
        profileSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(profileSubtitle);
        profile.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        profileAction = TravelUi.text(this, "登录", 15, TravelUi.WHITE, true);
        profileAction.setGravity(Gravity.CENTER);
        profileAction.setPadding(dp(18), dp(10), dp(18), dp(10));
        profileAction.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                TravelUi.fill(TravelUi.BLUE, dp(20)), TravelUi.fill(TravelUi.WHITE, dp(20))));
        profileAction.setClickable(true);
        profileAction.setFocusable(true);
        profileAction.setOnClickListener(v -> {
            // Read-failure card (#235): retry the read in place instead
            // of sending a still-signed-in user to the login entry.
            if (profileUnavailable) refreshProfile();
            else open(AccountActivity.class);
        });
        profile.addView(profileAction, new LinearLayout.LayoutParams(-2, -2));
        profile.setClickable(true);
        profile.setFocusable(true);
        profile.setContentDescription("账户资料");
        profile.setOnClickListener(v -> open(AccountActivity.class));

        View glass = TravelUi.glassWrap(this, hero, profile, 24);
        FrameLayout.LayoutParams glassParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        glassParams.setMargins(dp(12), 0, dp(12), 0);
        wrap.addView(glass, glassParams);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(262)));
        return wrap;
    }

    private GradientDrawable roundedHero() {
        GradientDrawable hero = TravelUi.hero();
        hero.setCornerRadius(dp(28));
        return hero;
    }

    /** Three tappable cells: 历史行程 / 收藏地点 / 游记 counts, filled in off-thread. */
    private View overview() {
        LinearLayout card = TravelUi.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setPadding(dp(8), dp(14), dp(8), dp(14));
        historyCount = stat(card, "历史行程", ItineraryHistoryActivity.class);
        divider(card);
        placesCount = stat(card, "收藏地点", PlacesActivity.class);
        divider(card);
        notesCount = stat(card, "游记", TravelNotesActivity.class);
        return card;
    }

    private TextView stat(LinearLayout parent, String label, Class<? extends Activity> screen) {
        LinearLayout cell = TravelUi.column(this);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(4), dp(6), dp(4), dp(6));
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(0x190a6e7e),
                TravelUi.fill(0x00000000, dp(16)), TravelUi.fill(TravelUi.WHITE, dp(16))));
        cell.setClickable(true);
        cell.setFocusable(true);
        TextView number = TravelUi.text(this, "—", 22, TravelUi.BLUE, true);
        number.setGravity(Gravity.CENTER);
        cell.addView(number);
        TextView caption = TravelUi.text(this, label, 13, TravelUi.SECONDARY, false);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0, dp(2), 0, 0);
        cell.addView(caption);
        cell.setOnClickListener(v -> open(screen));
        parent.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        return number;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(TravelUi.LINE);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(1), -1);
        params.setMargins(0, dp(6), 0, dp(6));
        parent.addView(line, params);
    }

    /**
     * One shared glass surface for all three categories (#66): a header
     * with the category icon and 查看全部， then the newest three records,
     * each with its left icon and only an expansion hint on the right
     * (#64). Tapping a row expands that single row in place.
     */
    private View previews() {
        LinearLayout card = TravelUi.card(this);
        card.setPadding(dp(18), dp(6), dp(18), dp(10));
        ProfilePreview.Kind[] kinds = ProfilePreview.Kind.values();
        for (int i = 0; i < kinds.length; i++) {
            if (i > 0) TravelUi.separator(this, card);
            card.addView(previewHeader(kinds[i]));
            LinearLayout body = TravelUi.column(this);
            previewBodies[i] = body;
            card.addView(body);
            renderSection(kinds[i], ProfilePreview.Section.loading(), Map.of());
        }
        return card;
    }

    private View previewHeader(ProfilePreview.Kind kind) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(10), 0, dp(4));
        header.addView(kindIcon(kind, 36));
        TextView name = TravelUi.text(this, kind.label, 16, TravelUi.INK, true);
        name.setPadding(dp(10), 0, 0, 0);
        header.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        TextView all = TravelUi.text(this, "查看全部 ›", 14, TravelUi.BLUE, true);
        all.setGravity(Gravity.CENTER);
        all.setMinHeight(dp(48));
        all.setPadding(dp(10), 0, dp(2), 0);
        all.setClickable(true);
        all.setFocusable(true);
        all.setContentDescription("查看全部" + kind.label);
        all.setOnClickListener(v -> openAll(kind));
        header.addView(all);
        return header;
    }

    private TextView kindIcon(ProfilePreview.Kind kind, int sizeDp) {
        TextView icon = TravelUi.text(this, kind.glyph, sizeDp > 32 ? 16 : 14,
                TravelUi.BLUE, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, dp(sizeDp / 2)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return icon;
    }

    private void openAll(ProfilePreview.Kind kind) {
        switch (kind) {
            case HISTORY: open(ItineraryHistoryActivity.class); break;
            case SAVED: open(PlacesActivity.class); break;
            case NOTE: openNotes(null); break;
        }
    }

    /** Direct entry for one preview row; label and action travel together. */
    private static final class Direct {
        final String label;
        final Runnable action;
        Direct(String label, Runnable action) { this.label = label; this.action = action; }
    }

    private void renderSection(ProfilePreview.Kind kind, ProfilePreview.Section section,
                               Map<String, Direct> directById) {
        LinearLayout body = previewBodies[kind.ordinal()];
        body.setTag(new Object[]{section, directById});
        body.removeAllViews();
        if (section.state != ProfilePreview.State.ROWS) {
            String message;
            switch (section.state) {
                case LOADING: message = "正在读取…"; break;
                case FAILED: message = "暂时无法读取" + kind.label + "，点「查看全部」重试。"; break;
                default: message = "还没有" + kind.label + "。"; break;
            }
            TextView empty = TravelUi.text(this, message, 14, TravelUi.SECONDARY, false);
            empty.setPadding(dp(46), dp(6), 0, dp(12));
            body.addView(empty);
            return;
        }
        for (int i = 0; i < section.rows.size(); i++) {
            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(TravelUi.LINE);
                line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams lineParams =
                    new LinearLayout.LayoutParams(-1, dp(1));
                lineParams.leftMargin = dp(46);
                body.addView(line, lineParams);
            }
            body.addView(previewRow(kind, section.rows.get(i),
                directById.get(section.rows.get(i).id)));
        }
    }

    private View previewRow(ProfilePreview.Kind kind, ProfilePreview.Row row, Direct direct) {
        LinearLayout wrap = TravelUi.column(this);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(56));
        head.setPadding(0, dp(8), 0, dp(8));
        head.addView(kindIcon(kind, 32));
        LinearLayout words = TravelUi.column(this);
        words.setPadding(dp(12), 0, dp(8), 0);
        TextView title = TravelUi.text(this, row.title, 15, TravelUi.INK, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(title);
        TextView summary = TravelUi.text(this, row.summary, 13, TravelUi.SECONDARY, false);
        summary.setMaxLines(1);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        summary.setPadding(0, dp(2), 0, 0);
        words.addView(summary);
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        TextView chevron = TravelUi.text(this, "⌄", 18, TravelUi.SECONDARY, false);
        chevron.setGravity(Gravity.CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(chevron, new LinearLayout.LayoutParams(dp(32), dp(48)));
        head.setClickable(true);
        head.setFocusable(true);
        head.setContentDescription(kind.label + "：" + row.title + "，" + row.summary);
        wrap.addView(head);

        LinearLayout detail = TravelUi.column(this);
        detail.setPadding(dp(44), 0, dp(4), dp(12));
        detail.setVisibility(View.GONE);
        TextView detailText = TravelUi.text(this, row.detail, 14, TravelUi.INK, false);
        detailText.setLineSpacing(0, 1.25f);
        detail.addView(detailText);
        if (direct != null) {
            TextView go = TravelUi.text(this, direct.label + " ›", 14, TravelUi.BLUE, true);
            go.setMinHeight(dp(48));
            go.setGravity(Gravity.CENTER_VERTICAL);
            go.setClickable(true);
            go.setFocusable(true);
            go.setContentDescription(direct.label + "：" + row.title);
            go.setOnClickListener(v -> direct.action.run());
            LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(-2, -2);
            goParams.topMargin = dp(4);
            detail.addView(go, goParams);
        }
        wrap.addView(detail);

        boolean expanded = row.id.equals(expandedIds[kind.ordinal()]);
        detail.setVisibility(expanded ? View.VISIBLE : View.GONE);
        chevron.setRotation(expanded ? 180f : 0f);
        head.setOnClickListener(v -> {
            expandedIds[kind.ordinal()] =
                ProfilePreview.toggle(expandedIds[kind.ordinal()], row.id);
            // Re-render only this section so the previously open row
            // collapses; rows and direct actions are rebuilt from the
            // last loaded section kept in the view tags.
            LinearLayout sectionBody = previewBodies[kind.ordinal()];
            Object saved = sectionBody.getTag();
            if (saved instanceof Object[]) {
                Object[] pair = (Object[]) saved;
                @SuppressWarnings("unchecked")
                Map<String, Direct> directs = (Map<String, Direct>) pair[1];
                renderSection(kind, (ProfilePreview.Section) pair[0], directs);
            }
        });
        return wrap;
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = top;
        return params;
    }

    private void refreshCounts() {
        links.execute(() -> {
            // Counts and previews read the same device-local stores in one
            // pass; each category fails on its own so one broken store
            // does not blank the others (issue #64).
            String history = "—";
            ProfilePreview.Section historySection;
            Map<String, Direct> historyDirect = new HashMap<>();
            try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                // Exact total and newest previews from one consistent
                // read, so they cannot straddle a concurrent save or
                // import (#482, as saved places already do in #260).
                DeviceItineraryStore.Snapshot snapshot =
                    store.snapshot(ProfilePreview.RECENT_LIMIT);
                history = Integer.toString(snapshot.total);
                List<ProfilePreview.Row> rows = new ArrayList<>();
                for (DeviceItineraryStore.Entry entry : snapshot.recent) {
                    rows.add(ProfilePreview.history(entry.id, entry.title,
                        // Year shown outside the current year (#671),
                        // so same month/day/time trips stay distinct.
                        DateFormat.format(HistoryDetail.datePattern(
                            entry.createdAt, System.currentTimeMillis(),
                            "M月d日 HH:mm"), entry.createdAt).toString(),
                        entry.demo, entry.snapshot, entry.preferences, entry.routeEdited(),
                        entry.stopNames(), entry.dayLabels(),
                        entry.dayStopNames(), entry.scheduled()));
                    long id = entry.id;
                    boolean hasRoute = entry.hasRoute();
                    DeviceItineraryStore.Entry selected = entry;
                    historyDirect.put(Long.toString(id), new Direct("打开行程", () -> {
                        // Latest explicit choice supersedes any
                        // undelivered earlier navigation (#668).
                        pendingLaunches.claimLaunch();
                        if (hasRoute) startActivity(ItineraryRouteActivity.open(this, id));
                        // Route-less records open their own detail page;
                        // the list would drop the selection (#267).
                        else startActivity(ItineraryDetailActivity.open(this, selected, false, false));
                    }));
                }
                historySection = ProfilePreview.Section.of(rows, false);
            } catch (RuntimeException failed) {
                historySection = ProfilePreview.Section.of(List.of(), true);
            }

            String places = "—";
            ProfilePreview.Section savedSection;
            Map<String, Direct> savedDirect = new HashMap<>();
            try {
                // Exact total and newest previews from one snapshot
                // read, so they cannot straddle a concurrent save
                // (#172, #260).
                SavedPlaceLinks.SavedSnapshot snapshot =
                    SavedPlaceLinks.savedSnapshot(this, ProfilePreview.RECENT_LIMIT);
                places = Integer.toString(snapshot.total);
                List<ProfilePreview.Row> rows = new ArrayList<>();
                for (SavedPlaceLinks.SavedPreview place : snapshot.recent) {
                    rows.add(ProfilePreview.saved(place.id, place.name, place.category,
                        place.address, place.description));
                    String id = place.id;
                    savedDirect.put(id, place.hasCoordinates
                        ? new Direct("在地图查看", () -> openSavedOnMap(id))
                        : new Direct("查看收藏", () -> open(PlacesActivity.class)));
                }
                savedSection = ProfilePreview.Section.of(rows, false);
            } catch (Exception failed) {
                savedSection = ProfilePreview.Section.of(List.of(), true);
            }

            String notes = "—";
            ProfilePreview.Section noteSection;
            Map<String, Direct> noteDirect = new HashMap<>();
            try (NotesStore store = new NotesStore(getApplicationContext())) {
                // Only the previewed three bodies plus the total
                // (#840): older notes must not delay this refresh
                // or the notebook entry queued behind it.
                NotesStore.Preview preview =
                    store.preview(ProfilePreview.RECENT_LIMIT);
                notes = Integer.toString(preview.total);
                List<ProfilePreview.Row> rows = new ArrayList<>();
                for (NotesStore.Note note : preview.recent) {
                    rows.add(ProfilePreview.note(note.id, note.title, note.body,
                        // Received notes keep their place as text only
                        // (receivedPlace), never as a local pin (#262).
                        note.pin == null ? note.receivedPlace : note.pin.label,
                        DateFormat.format("M月d日", note.updatedAt).toString(),
                        note.imported));
                    String id = note.id;
                    noteDirect.put(id, new Direct("打开游记", () -> openNotes(id)));
                }
                noteSection = ProfilePreview.Section.of(rows, false);
            } catch (RuntimeException failed) {
                noteSection = ProfilePreview.Section.of(List.of(), true);
            }

            String historyTotal = history, placesTotal = places, notesTotal = notes;
            ProfilePreview.Section historyRows = historySection;
            ProfilePreview.Section savedRows = savedSection;
            ProfilePreview.Section noteRows = noteSection;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                historyCount.setText(historyTotal);
                placesCount.setText(placesTotal);
                notesCount.setText(notesTotal);
                renderSection(ProfilePreview.Kind.HISTORY, historyRows, historyDirect);
                renderSection(ProfilePreview.Kind.SAVED, savedRows, savedDirect);
                renderSection(ProfilePreview.Kind.NOTE, noteRows, noteDirect);
            });
        });
    }

    private void openSavedOnMap(String id) {
        long claim = savedMapGate.beginLaunch(id, pendingLaunches);
        // Record the undelivered launch for recreation (#838),
        // including a re-tap that reselects the in-flight read.
        pendingPinId = id;
        pendingPinClaim = claim == 0 ? savedMapGate.claimOf(id) : claim;
        if (claim == 0) return; // Already reading this place (#481, #784).
        try {
            links.execute(() -> {
                Intent map = null;
                boolean readFailed = false;
                try { map = SavedPlaceLinks.openMap(this, id); }
                catch (Exception failed) { readFailed = true; }
                Intent target = map;
                // A transient read failure is not a removal (issue #259):
                // only a successful read with no hit says 已不在收藏.
                ProfilePreview.SavedMapOutcome outcome =
                    ProfilePreview.savedMapOutcome(readFailed, target != null);
                runOnUiThread(() -> {
                    Runnable deliver = () -> {
                        if (id != null && id.equals(pendingPinId))
                            pendingPinId = null;
                        savedMapGate.finish(id);
                        if (isFinishing() || isDestroyed()) return;
                        if (outcome == ProfilePreview.SavedMapOutcome.OPEN) startActivity(target);
                        else Toast.makeText(this, ProfilePreview.savedMapMessage(outcome),
                                Toast.LENGTH_SHORT).show();
                    };
                    switch (ProfilePreview.savedMapDelivery(
                            isFinishing() || isDestroyed(), resumed)) {
                        case DELIVER:
                            // A later tap on another entry already
                            // claimed the launch (#627): this earlier
                            // outcome releases its gate, never stacks
                            // its page over the newer tap's target.
                            if (pendingLaunches.isLatestLaunch(claim)) deliver.run();
                            else savedMapGate.finish(id);
                            break;
                        case DEFER:
                            pendingLaunches.deferLaunch(claim, deliver,
                                () -> savedMapGate.finish(id));
                            break;
                        default: savedMapGate.finish(id); break; // DROP: page is gone.
                    }
                });
            });
        } catch (RuntimeException rejected) {
            if (id != null && id.equals(pendingPinId)) pendingPinId = null;
            savedMapGate.finish(id);
            throw rejected;
        }
    }

    private void open(Class<? extends Activity> screen) {
        if (screen == TravelNotesActivity.class) {
            // The notebook gate selects a new or existing read (#627, #784).
            openNotes(null);
            return;
        }
        // A synchronous launch is still the latest explicit choice
        // (#668): claim the shared order so an earlier async outcome
        // still in flight or deferred is released instead of
        // stacking its page over this one or popping up on return.
        pendingLaunches.claimLaunch();
        if (screen == PlacesActivity.class) {
            // Every "收藏地点" entry (overview stat, preview header) lands
            // here; open the saved-marks screen directly, not search
            // (issue #173). Search stays one tap away on that page.
            startActivity(new Intent(this, PlacesActivity.class)
                    .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, DeviceItineraryStore.PLACE_OWNER)
                    .putExtra(PlacesActivity.EXTRA_START_SAVED, true));
            return;
        }
        startActivity(new Intent(this, screen));
    }

    /** Notebook entry, optionally straight into one note (issue #64). */
    private void openNotes(String noteId) {
        long claim = notesLaunch.beginLaunch(noteId, pendingLaunches);
        if (claim == 0) return; // Reuse this note's read (#258, #715, #784).
        // Keep both overview buttons tappable: after a different choice
        // a tap can reselect their shared in-flight read (#784).
        links.execute(() -> {
            Intent notes = new Intent(this, TravelNotesActivity.class);
            if (noteId != null) notes.putExtra(TravelNotesActivity.EXTRA_OPEN_NOTE, noteId);
            try { TravelNotesActivity.withSavedPins(notes, SavedPlaceLinks.forNotebook(this)); }
            catch (Exception failed) {
                // The notebook still opens, but the failure travels with
                // it (#333): the editor keeps a retryable 关联地点 entry
                // instead of silently treating this as no saved places.
                TravelNotesActivity.withSavedPinsFailed(notes);
            }
            runOnUiThread(() -> {
                // Deliver like the saved-map entry (#354/#443): only a
                // resumed page launches at once; a paused page (user
                // already on another tab) defers to onResume, and a
                // gone page drops it. The gate is released
                // on delivery/drop, never while deferred.
                Runnable release = () -> notesLaunch.finish(noteId);
                Runnable deliver = () -> {
                    release.run();
                    if (!isFinishing() && !isDestroyed())
                        startActivityForResult(notes, NOTE_SCREEN);
                };
                switch (ProfilePreview.savedMapDelivery(
                        isFinishing() || isDestroyed(), resumed)) {
                    case DELIVER:
                        if (pendingLaunches.isLatestLaunch(claim)) deliver.run();
                        else release.run();
                        break;
                    case DEFER:
                        pendingLaunches.deferLaunch(claim, deliver, release);
                        break;
                    default: release.run(); break; // DROP: page is gone.
                }
            });
        });
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != NOTE_SCREEN || result != RESULT_OK || data == null
                || !TravelNotesActivity.ACTION_VIEW_PIN.equals(
                    data.getStringExtra(TravelNotesActivity.EXTRA_RESULT_ACTION))) return;
        String id = data.getStringExtra(TravelNotesActivity.EXTRA_PIN_ID);
        openSavedOnMap(id);
    }

    /** Reads the active account off-thread and renders its card state. */
    private void refreshProfile() {
        links.execute(() -> {
            ProfileCard card;
            Bitmap avatar = null;
            try (AccountStore store = new AccountStore(this)) {
                AccountStore.Account account = store.getActiveAccount();
                if (account != null) {
                    try { avatar = store.loadAvatar(account.id); }
                    catch (Exception ignored) { /* Default glyph stands in. */ }
                    card = ProfileCard.of(account.nickname, account.username, avatar != null);
                } else {
                    card = ProfileCard.of(null, null, false);
                }
            } catch (RuntimeException unreadable) {
                // A broken account store must not blank the page, and a
                // transient read failure is not a logout (#235): show
                // the unavailable card with a retry, never 未登录/登录.
                card = ProfileCard.unavailable();
            }
            Bitmap loaded = avatar;
            ProfileCard state = card;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (loaded != null) loaded.recycle();
                    return;
                }
                profileUnavailable = state.unavailable;
                profileTitle.setText(state.title);
                profileSubtitle.setText(state.subtitle);
                profileAction.setText(state.action);
                profileAction.setContentDescription(state.unavailable ? "重试读取账号"
                        : state.signedIn ? "账户资料" : "登录");
                avatarGlyph.setText(state.glyph);
                if (state.showPhoto && loaded != null) {
                    avatarPhoto.setImageBitmap(loaded);
                    avatarPhoto.setVisibility(View.VISIBLE);
                    avatarGlyph.setVisibility(View.GONE);
                } else {
                    avatarPhoto.setImageBitmap(null);
                    avatarPhoto.setVisibility(View.GONE);
                    avatarGlyph.setVisibility(View.VISIBLE);
                    if (loaded != null) loaded.recycle();
                }
                Bitmap previous = shownAvatar;
                shownAvatar = state.showPhoto ? loaded : null;
                if (previous != null && previous != shownAvatar) previous.recycle();
            });
        });
    }

    @Override protected void onDestroy() {
        pendingLaunches.dropPendingLaunch();
        links.shutdownNow();
        if (shownAvatar != null) shownAvatar.recycle();
        super.onDestroy();
    }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
