package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.TextUtils;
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
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.notes.NotesStore;
import com.example.travelguide.notes.TravelNotesActivity;
import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.places.SavedPlaceLinks;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.ui.TravelUi;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 我的页: hero cover with a glass profile card over its lower edge, a
 * three-cell overview (history / saved places / notes), then a two-column
 * entry grid. All data is device-local; no login is required.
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
    private TextView historyCount;
    private TextView placesCount;
    private TextView notesCount;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(20), dp(16), dp(20), dp(24));
        body.addView(heroWithProfile());
        body.addView(overview(), spaced(dp(16)));
        body.addView(TravelUi.section(this, "旅行记录"));
        body.addView(entryGrid());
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

    @Override protected void onResume() {
        super.onResume();
        refreshCounts();
        refreshProfile();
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
        profileAction.setOnClickListener(v -> open(AccountActivity.class, v));
        profile.addView(profileAction, new LinearLayout.LayoutParams(-2, -2));
        profile.setClickable(true);
        profile.setFocusable(true);
        profile.setContentDescription("账户资料");
        profile.setOnClickListener(v -> open(AccountActivity.class, v));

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
        cell.setOnClickListener(v -> open(screen, v));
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

    /** Two-column entry grid; every card jumps, so every card carries ›. */
    private View entryGrid() {
        LinearLayout grid = TravelUi.column(this);
        LinearLayout first = gridRow();
        first.addView(entry("历", "历史行程", "查看保存的行程", ItineraryHistoryActivity.class), cellParams(true));
        first.addView(entry("记", "游记", "记录沿途见闻", TravelNotesActivity.class), cellParams(false));
        grid.addView(first);
        LinearLayout second = gridRow();
        second.addView(entry("藏", "收藏地点", "地图上的标记", PlacesActivity.class), cellParams(true));
        second.addView(entry("账", "旧版账号资料", "本机账号与头像", AccountActivity.class), cellParams(false));
        grid.addView(second, spaced(dp(12)));
        return grid;
    }

    private LinearLayout gridRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private LinearLayout.LayoutParams cellParams(boolean left) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (left) params.rightMargin = dp(6); else params.leftMargin = dp(6);
        return params;
    }

    private View entry(String glyph, String name, String subtitle, Class<? extends Activity> screen) {
        LinearLayout card = TravelUi.card(this);
        card.setMinimumHeight(dp(118));
        card.setForeground(new RippleDrawable(ColorStateList.valueOf(0x190a6e7e),
                TravelUi.fill(0x00000000, dp(24)), TravelUi.fill(TravelUi.WHITE, dp(24))));
        card.setClickable(true);
        card.setFocusable(true);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = TravelUi.text(this, glyph, 17, TravelUi.BLUE, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, dp(20)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView arrow = TravelUi.text(this, "›", 20, TravelUi.SECONDARY, false);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(arrow);
        card.addView(top);
        TextView title = TravelUi.text(this, name, 17, TravelUi.INK, true);
        title.setPadding(0, dp(12), 0, 0);
        card.addView(title);
        TextView sub = TravelUi.text(this, subtitle, 13, TravelUi.SECONDARY, false);
        sub.setPadding(0, dp(3), 0, 0);
        card.addView(sub);
        card.setOnClickListener(v -> open(screen, v));
        return card;
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = top;
        return params;
    }

    private void refreshCounts() {
        links.execute(() -> {
            String history = count(() -> {
                try (DeviceItineraryStore store = new DeviceItineraryStore(this)) {
                    // Exact total; list() is only the newest page (issue #98).
                    return store.count();
                }
            });
            // Exact total; forNotebook() is the capped pin-candidate list (#172).
            String places = count(() -> SavedPlaceLinks.savedCount(this));
            String notes = count(() -> {
                try (NotesStore store = new NotesStore(getApplicationContext())) {
                    return store.list().size();
                }
            });
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                historyCount.setText(history);
                placesCount.setText(places);
                notesCount.setText(notes);
            });
        });
    }

    private interface Counter { int run() throws Exception; }

    private String count(Counter counter) {
        try { return Integer.toString(counter.run()); }
        catch (Exception ignored) { return "—"; }
    }

    private void open(Class<? extends Activity> screen, View trigger) {
        if (screen == PlacesActivity.class) {
            // Both "收藏地点" entries (overview stat and entry card) land
            // here; open the saved-marks screen directly, not search
            // (issue #173). Search stays one tap away on that page.
            startActivity(new Intent(this, PlacesActivity.class)
                    .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, DeviceItineraryStore.PLACE_OWNER)
                    .putExtra(PlacesActivity.EXTRA_START_SAVED, true));
            return;
        }
        if (screen != TravelNotesActivity.class) {
            startActivity(new Intent(this, screen));
            return;
        }
        trigger.setEnabled(false);
        links.execute(() -> {
            Intent notes = new Intent(this, TravelNotesActivity.class);
            try { TravelNotesActivity.withSavedPins(notes, SavedPlaceLinks.forNotebook(this)); }
            catch (Exception ignored) { /* Notebook still opens without pins. */ }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                trigger.setEnabled(true);
                startActivityForResult(notes, NOTE_SCREEN);
            });
        });
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != NOTE_SCREEN || result != RESULT_OK || data == null
                || !TravelNotesActivity.ACTION_VIEW_PIN.equals(
                    data.getStringExtra(TravelNotesActivity.EXTRA_RESULT_ACTION))) return;
        String id = data.getStringExtra(TravelNotesActivity.EXTRA_PIN_ID);
        links.execute(() -> {
            Intent map = null;
            try { map = SavedPlaceLinks.openMap(this, id); }
            catch (Exception ignored) { /* An invalid or removed pin is not opened. */ }
            Intent target = map;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (target != null) startActivity(target);
                else Toast.makeText(this, "这个地点已不在本机收藏中。", Toast.LENGTH_SHORT).show();
            });
        });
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
                // A broken account store must not blank the page; the
                // signed-out card still offers the login entry.
                card = ProfileCard.of(null, null, false);
            }
            Bitmap loaded = avatar;
            ProfileCard state = card;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (loaded != null) loaded.recycle();
                    return;
                }
                profileTitle.setText(state.title);
                profileSubtitle.setText(state.subtitle);
                profileAction.setText(state.action);
                profileAction.setContentDescription(state.signedIn ? "账户资料" : "登录");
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
        links.shutdownNow();
        if (shownAvatar != null) shownAvatar.recycle();
        super.onDestroy();
    }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
