package com.example.travelguide.accounts;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import com.example.travelguide.ui.GlassDetails;
import com.example.travelguide.R;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.places.PlacesActivity;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns the local sign-in and profile screens. No storage permission is required. */
public final class AccountActivity extends Activity {
    private static final String TAG = "TravelAccount";
    private static final int CHOOSE_AVATAR = 207;
    private static final String CHOOSER_ACCOUNT = "chooser_account";
    private static final String GUEST_REGISTRATION = "guest_registration";
    private static final String GUEST_USERNAME = "guest_username";
    private static final String GUEST_NICKNAME = "guest_nickname";
    private static final String NICKNAME_ACCOUNT = "nickname_account";
    private static final String NICKNAME_SAVED = "nickname_saved";
    private static final String NICKNAME_DRAFT = "nickname_draft";
    private static final String PENDING_AVATAR_SAVE = "pending_avatar_save";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AccountStore store;
    private LinearLayout page;
    private LinearLayout form;
    private long chooserAccount = -1;
    private boolean busy;
    private boolean showingGuest;
    // First onResume follows onCreate, whose own session read is
    // already in flight; only later returns need a re-check (#718).
    private boolean resumedOnce;
    private String enteredKind;
    // Unsaved guest-form state (#215): mode plus non-sensitive inputs,
    // restored after recreation; the password is never kept here.
    private GuestDraft guestDraft = GuestDraft.of(false, null, null);
    private EditText guestUsername;
    private EditText guestNickname;
    // Profile nickname field as last rendered (#216), so a re-render
    // after saving an avatar can keep an unsaved nickname edit.
    private EditText nicknameField;
    private long nicknameAccountId = -1;
    private String nicknameSaved;
    // Unsaved nickname text as restored from saved state, before the
    // profile first renders in a recreated instance (#345). While a
    // field is visible its live text is authoritative instead.
    private String nicknameDraftText;
    // An avatar save still running (or finished but not yet shown)
    // across recreation (#485): retained in-process so the recreated
    // page receives the one submitted save's outcome instead of
    // silence. The image is never re-read or re-written to recover
    // the notice. If the process dies first, nothing is retained and
    // the saved-state flag lets the new page say so honestly.
    private static PendingAvatarSave retainedAvatarSave;
    private PendingAvatarSave attachedAvatarSave;
    private boolean avatarSaveStartedHere;
    private final Runnable avatarSaveWakeup =
        () -> runOnUiThread(this::deliverAvatarSave);
    // A guest sign-in/registration still running (or finished but
    // not yet shown) across recreation (#602): retained in-process
    // so the recreated page receives the one submitted operation's
    // outcome and refreshes to the real session instead of staying
    // on the form while already signed in. The password is never
    // retained and the operation is never re-submitted; if the
    // process dies first, the recreated page's session re-read
    // settles the state (account and session write atomically).
    private static PendingGuestAuth retainedGuestAuth;
    private PendingGuestAuth attachedGuestAuth;
    private boolean guestAuthStartedHere;
    private final Runnable guestAuthWakeup =
        () -> runOnUiThread(this::deliverGuestAuth);
    // A local logout still running (or finished but not yet shown)
    // across recreation (#617): retained in-process so the
    // recreated page receives the one submitted logout's outcome
    // and refreshes to the real session instead of staying on the
    // profile while already signed out. The logout is never
    // re-submitted; if the process dies first, the recreated
    // page's session re-read settles the state.
    private static PendingLogout retainedLogout;
    private PendingLogout attachedLogout;
    private boolean logoutStartedHere;
    private final Runnable logoutWakeup =
        () -> runOnUiThread(this::deliverLogout);
    // A nickname save still running (or finished but not yet
    // shown) across recreation (#632): retained in-process so the
    // recreated page receives the one submitted save's outcome
    // and re-reads the stored nickname instead of keeping a draft
    // that cannot prove whether the write landed. The save is
    // never re-submitted; if the process dies first, nothing is
    // retained and the recreated page's session re-read settles
    // the state.
    private static PendingNicknameSave retainedNicknameSave;
    private PendingNicknameSave attachedNicknameSave;
    private boolean nicknameSaveStartedHere;
    private final Runnable nicknameSaveWakeup =
        () -> runOnUiThread(this::deliverNicknameSave);

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        store = new AccountStore(this);
        if (savedState != null) {
            chooserAccount = savedState.getLong(CHOOSER_ACCOUNT, -1);
            guestDraft = GuestDraft.of(savedState.getBoolean(GUEST_REGISTRATION),
                    savedState.getString(GUEST_USERNAME),
                    savedState.getString(GUEST_NICKNAME));
            // Unsaved profile nickname (#345): the whole draft triple
            // rides in saved state so rotation does not revert the
            // field to the stored nickname. Resolve still refuses to
            // show it for a different account.
            nicknameAccountId = savedState.getLong(NICKNAME_ACCOUNT, -1);
            nicknameSaved = savedState.getString(NICKNAME_SAVED);
            nicknameDraftText = savedState.getString(NICKNAME_DRAFT);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(16), dp(20), dp(32));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        View tabs = TravelUi.tabs(this, TravelUi.Tab.ME);
        TravelUi.dock(this, root, tabs);
        setContentView(root);
        TravelUi.reveal(tabs, 3 * TravelUi.STAGGER_STEP_MS);
        setTitle("我的账户");
        hero("我的账户");
        page.addView(GlassDetails.skeletonCard(this, "正在加载账号"), row());
        page.addView(GlassDetails.skeletonCard(this, "正在加载账号"), row());
        enterPage("loading");
        submit(() -> {}, null);
        if (retainedGuestAuth != null && retainedGuestAuth.isActive()) {
            attachedGuestAuth = retainedGuestAuth;
            guestAuthStartedHere = false;
            attachedGuestAuth.attach(guestAuthWakeup);
        }
        if (retainedLogout != null && retainedLogout.isActive()) {
            attachedLogout = retainedLogout;
            logoutStartedHere = false;
            attachedLogout.attach(logoutWakeup);
        }
        if (retainedNicknameSave != null && retainedNicknameSave.isActive()) {
            attachedNicknameSave = retainedNicknameSave;
            nicknameSaveStartedHere = false;
            attachedNicknameSave.attach(nicknameSaveWakeup);
        }
        if (retainedAvatarSave != null && retainedAvatarSave.isActive()) {
            attachedAvatarSave = retainedAvatarSave;
            avatarSaveStartedHere = false;
            attachedAvatarSave.attach(avatarSaveWakeup);
        } else if (savedState != null
                && savedState.getBoolean(PENDING_AVATAR_SAVE)) {
            // The process died while the save ran: its outcome is
            // unconfirmed, and re-saving could repeat a write that
            // already landed.
            retainedAvatarSave = null;
            showToast("头像保存结果未能确认，请查看当前头像，避免重复选择。");
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // A saved page may return in place rather than be recreated.
        if (attachedNicknameSave != null && attachedNicknameSave.isActive())
            attachedNicknameSave.attach(nicknameSaveWakeup);
        if (!resumedOnce) {
            resumedOnce = true;
            return;
        }
        // Another account page may have switched the local session
        // while this page sat in the back stack (#718): a profile
        // returning to the foreground re-reads the real session
        // instead of presenting the old account as current. The
        // guest form is left alone (its typed fields, password
        // included, are not ours to redraw away), a busy page's
        // own callback refreshes, and a retained outcome's
        // delivery refreshes the recreated page. An unsaved
        // nickname draft survives the re-render for the same
        // account and is refused for a different one (#345).
        if (busy || showingGuest || !"profile".equals(enteredKind)) return;
        enqueue(() -> {}, null);
    }

    /** Show the retained guest-auth outcome exactly once (#602). */
    private void deliverGuestAuth() {
        PendingGuestAuth pending = attachedGuestAuth;
        if (pending == null || isDestroyed() || isFinishing()) return;
        if (!pending.tryConsume()) return;
        if (retainedGuestAuth == pending) retainedGuestAuth = null;
        String message = pending.message();
        if (message != null) showToast(message);
        // The instance that submitted re-renders from its own
        // callback; a recreated page may have read the session
        // before the write landed and be showing the form, so on
        // success refresh once more to the real session. A failure
        // keeps the form already on screen, with the result above.
        if (pending.succeeded() && !guestAuthStartedHere)
            enqueue(() -> {}, null);
    }

    /** Show the retained logout outcome exactly once (#617). */
    private void deliverLogout() {
        PendingLogout pending = attachedLogout;
        if (pending == null || isDestroyed() || isFinishing()) return;
        if (!pending.tryConsume()) return;
        if (retainedLogout == pending) retainedLogout = null;
        String message = pending.message();
        if (message != null) showToast(message);
        // The instance that submitted re-renders from its own
        // callback; a recreated page may have read the session
        // before the clear landed and be showing the profile, so
        // re-read the real session once -- login form after a
        // confirmed clear, profile kept when the clear or the
        // re-read failed. Success is never assumed and the logout
        // is never submitted again.
        if (!logoutStartedHere)
            enqueue(() -> {}, null);
    }

    private boolean savingNickname(long accountId) {
        return attachedNicknameSave != null && attachedNicknameSave.accountId == accountId
                && attachedNicknameSave.isActive();
    }

    /** Show the retained nickname-save outcome exactly once (#632). */
    private void deliverNicknameSave() {
        PendingNicknameSave pending = attachedNicknameSave;
        if (pending == null || isDestroyed() || isFinishing()) return;
        if (!pending.tryConsume(nicknameSaveWakeup)) return;
        if (retainedNicknameSave == pending) retainedNicknameSave = null;
        String message = pending.message();
        if (message != null) showToast(message);
        // Rebase on this save, even if newer text happens to match
        // the previous nickname (#800). Keep the live field attached
        // for edits after a failed re-read (#655); never submit them.
        nicknameSaved = NicknameDraft.afterSave(nicknameAccountId, nicknameSaved,
                pending.accountId, pending.submittedInput, pending.succeeded());
        if (nicknameField != null) nicknameDraftText = nicknameField.getText().toString();
        // The instance that submitted re-renders from its own
        // callback; a recreated page may have read the old record
        // before the write landed, so re-read the real profile
        // once -- stored nickname after a landed save, draft kept
        // after a failure. The write is never submitted again.
        if (!nicknameSaveStartedHere)
            enqueue(() -> {}, null);
    }

    /** Show the retained avatar-save outcome exactly once (#485). */
    private void deliverAvatarSave() {
        PendingAvatarSave pending = attachedAvatarSave;
        if (pending == null || isDestroyed() || isFinishing()) return;
        if (!pending.tryConsume()) return;
        if (retainedAvatarSave == pending) retainedAvatarSave = null;
        String message = pending.message();
        if (message != null) showToast(message);
        // The instance that submitted the save re-renders from its
        // own callback; a recreated page refreshed before the write
        // landed, so refresh once more to show the saved avatar.
        // A failure keeps the old avatar already on screen.
        if (pending.succeeded() && !avatarSaveStartedHere)
            enqueue(() -> {}, null);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putLong(CHOOSER_ACCOUNT, chooserAccount);
        captureGuestDraft();
        out.putBoolean(GUEST_REGISTRATION, guestDraft.registration);
        out.putString(GUEST_USERNAME, guestDraft.username);
        out.putString(GUEST_NICKNAME, guestDraft.nickname);
        // Capture the visible field's live text; before the profile
        // renders in a recreated instance, keep the restored text so
        // a second rotation does not lose it either (#345).
        if (nicknameField != null) nicknameDraftText = nicknameField.getText().toString();
        out.putLong(NICKNAME_ACCOUNT, nicknameAccountId);
        // The write may land between saving state and handing off its
        // outcome. Leave a newer edit explicitly dirty in that snapshot.
        out.putString(NICKNAME_SAVED, savingNickname(nicknameAccountId)
                && !attachedNicknameSave.submittedInput.equals(nicknameDraftText)
                ? null : nicknameSaved);
        out.putString(NICKNAME_DRAFT, nicknameDraftText);
        // Only the restored or resumed page may now settle that snapshot.
        if (attachedNicknameSave != null) attachedNicknameSave.detach(nicknameSaveWakeup);
        out.putBoolean(PENDING_AVATAR_SAVE,
            retainedAvatarSave != null && retainedAvatarSave.isActive());
        super.onSaveInstanceState(out);
    }

    /** Snapshot the visible guest form (never the password) for restore. */
    private void captureGuestDraft() {
        if (!showingGuest || guestUsername == null) return;
        guestDraft = GuestDraft.of(guestDraft.registration,
                guestUsername.getText().toString(),
                guestNickname == null ? guestDraft.nickname
                        : guestNickname.getText().toString());
    }

    @Override protected void onDestroy() {
        // Stop receiving the save outcome; it stays retained for the
        // recreated instance (#485). Leaving for good drops it, so a
        // stale notice cannot pop up on the next visit.
        if (attachedAvatarSave != null) attachedAvatarSave.detach(avatarSaveWakeup);
        if (isFinishing() && retainedAvatarSave == attachedAvatarSave)
            retainedAvatarSave = null;
        // Same for the guest-auth outcome (#602): it stays retained
        // for the recreated instance. Leaving for good drops only
        // an outcome that already finished -- the next visit's own
        // session re-read shows the real state, so no stale notice
        // pops up. A still-running submitted operation stays
        // retained (#695): the page reopened at once may read the
        // not-yet-signed-in state first, and only this outcome can
        // refresh it to the real session (or show the failure)
        // when the write lands. It is never re-submitted.
        if (attachedGuestAuth != null) attachedGuestAuth.detach(guestAuthWakeup);
        if (isFinishing() && retainedGuestAuth == attachedGuestAuth
                && attachedGuestAuth != null
                && attachedGuestAuth.isFinished())
            retainedGuestAuth = null;
        // Same for the logout outcome (#617): it stays retained
        // for the recreated instance; leaving for good drops it,
        // so a stale notice cannot pop up on the next visit (whose
        // own session re-read shows the real state either way).
        if (attachedLogout != null) attachedLogout.detach(logoutWakeup);
        if (isFinishing() && retainedLogout == attachedLogout)
            retainedLogout = null;
        // Same for the nickname-save outcome (#632): it stays
        // retained for the recreated instance; leaving for good
        // drops it, so a stale notice cannot pop up on the next
        // visit (whose own session re-read shows the real state).
        if (attachedNicknameSave != null)
            attachedNicknameSave.detach(nicknameSaveWakeup);
        if (isFinishing() && retainedNicknameSave == attachedNicknameSave)
            retainedNicknameSave = null;
        io.execute(store::close);
        io.shutdown();
        super.onDestroy();
    }

    private void showGuest(boolean registration) {
        showingGuest = true;
        guestDraft = GuestDraft.of(registration, guestDraft.username, guestDraft.nickname);
        nicknameField = null;
        nicknameAccountId = -1;
        nicknameSaved = null;
        nicknameDraftText = null;
        page.removeAllViews();
        hero(registration ? "注册本机账号" : "登录本机账号");
        form = TravelUi.card(this);
        page.addView(form, row());
        EditText username = field("账号（字母或数字开头）",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 32);
        EditText password = field("密码",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 128);
        EditText nickname = registration
                ? field("昵称（可选）", InputType.TYPE_CLASS_TEXT, 48) : null;
        guestUsername = username;
        guestNickname = nickname;
        username.setText(guestDraft.username);
        if (nickname != null) nickname.setText(guestDraft.nickname);

        addButton(registration ? "注册并登录" : "登录", true, v -> {
            if (busy) return;
            // An operation submitted before recreation may still be
            // running; a second submit would race its write (and a
            // duplicate registration) while its outcome is pending.
            if (retainedGuestAuth != null && retainedGuestAuth.isActive()) {
                showToast("正在处理，请稍候。");
                return;
            }
            String userInput = username.getText().toString();
            Editable passwordText = password.getText();
            char[] passwordInput = new char[passwordText.length()];
            passwordText.getChars(0, passwordText.length(), passwordInput, 0);
            final String nickInput = nickname == null ? null : nickname.getText().toString();
            passwordText.clear();
            // Retain the outcome (#602) so rotation during the write
            // cannot strand the recreated page on this form.
            PendingGuestAuth pending = new PendingGuestAuth();
            retainedGuestAuth = pending;
            attachedGuestAuth = pending;
            guestAuthStartedHere = true;
            pending.attach(guestAuthWakeup);
            enqueue(() -> {
                try {
                    if (registration) {
                        store.register(userInput, passwordInput, nickInput);
                    } else {
                        store.login(userInput, passwordInput);
                    }
                } finally {
                    Arrays.fill(passwordInput, '\0');
                }
            }, null, null, pending);
        });
        addButton(registration ? "返回登录" : "还没有账号？注册", false, v -> {
            if (busy) return;
            if (retainedGuestAuth != null && retainedGuestAuth.isActive()) {
                showToast("正在处理，请稍候。");
                return;
            }
            captureGuestDraft();
            showGuest(!registration);
        });
        enterPage(registration ? "register" : "login");
    }

    private void showProfile(AccountStore.Account account, Bitmap avatar,
                             boolean avatarFailed) {
        showingGuest = false;
        // Signed in: the guest draft has served its purpose, so a later
        // logout returns to a blank login, not the old registration.
        guestDraft = GuestDraft.of(false, null, null);
        guestUsername = null;
        guestNickname = null;
        page.removeAllViews();
        hero("我的");
        LinearLayout entries = TravelUi.card(this);
        entries.setPadding(dp(18), dp(6), dp(18), dp(6));
        page.addView(entries, row());
        form = entries;
        addJumpRow("旧版账号行程", v -> startActivity(new Intent(this, ItineraryHistoryActivity.class)
            .putExtra(ItineraryHistoryActivity.LEGACY_ACCOUNT, true)));
        TravelUi.separator(this, entries);
        // This entry promises the account's own local marks, so it
        // opens on the saved screen (#486) instead of running an
        // Amap search first; switching to 地点搜索 keeps that flow.
        addJumpRow("旧版地图标记", v -> startActivity(new Intent(this, PlacesActivity.class)
            .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, Long.toString(account.id))
            .putExtra(PlacesActivity.EXTRA_START_SAVED, true)));
        page.addView(TravelUi.section(this, "个人资料"));
        form = TravelUi.card(this);
        page.addView(form, row());
        if (avatar != null) {
            ImageView image = new ImageView(this);
            image.setContentDescription("账号头像");
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(avatar);
            image.setBackground(TravelUi.fill(TravelUi.PALE_BLUE, dp(48)));
            image.setClipToOutline(true);
            form.addView(image, new LinearLayout.LayoutParams(dp(96), dp(96)));
        } else {
            // A failed re-read is not "no avatar set" (#236): the saved
            // avatar may exist, it just could not be loaded for this draw.
            addText(avatarFailed ? "头像暂时无法读取，已显示默认头像" : "尚未设置头像", 15);
        }
        addButton("选择头像", false, v -> pickAvatar(account.id));
        addText("账号：" + account.username, 15);
        EditText nickname = field("昵称", InputType.TYPE_CLASS_TEXT, 48);
        String baseline = NicknameDraft.afterRead(nicknameAccountId, nicknameSaved,
                account.id, account.nickname, pending > 0 || savingNickname(account.id));
        String shownNickname = NicknameDraft.resolve(account.id, baseline,
                nicknameAccountId, nicknameSaved,
                nicknameField == null ? nicknameDraftText
                        : nicknameField.getText().toString());
        nickname.setText(shownNickname);
        nicknameField = nickname;
        nicknameAccountId = account.id;
        nicknameSaved = baseline;
        nicknameDraftText = shownNickname;
        addButton("保存昵称", true, v -> {
            if (busy) return;
            // A save submitted before recreation may still be
            // running; a second submit would race its write while
            // its outcome is pending.
            if (retainedNicknameSave != null
                    && retainedNicknameSave.isActive()) {
                showToast("正在保存昵称，请稍候。");
                return;
            }
            String input = nickname.getText().toString();
            // Retain the outcome (#632) so rotation during the
            // write cannot strand the recreated page on its draft.
            PendingNicknameSave pending =
                    new PendingNicknameSave(account.id, input);
            retainedNicknameSave = pending;
            attachedNicknameSave = pending;
            nicknameSaveStartedHere = true;
            pending.attach(nicknameSaveWakeup);
            enqueue(() -> store.updateNickname(account.id, input),
                    "昵称已保存。", null, null, null, pending);
        });
        form = page;
        addButton("退出登录", false, v -> {
            if (busy) return;
            // A logout submitted before recreation may still be
            // running; a second submit would race its clear while
            // its outcome is pending.
            if (retainedLogout != null && retainedLogout.isActive()) {
                showToast("正在退出，请稍候。");
                return;
            }
            // Retain the outcome (#617) so rotation during the
            // clear cannot strand the recreated page on the profile.
            PendingLogout pending = new PendingLogout();
            retainedLogout = pending;
            attachedLogout = pending;
            logoutStartedHere = true;
            pending.attach(logoutWakeup);
            enqueue(() -> store.logout(account.id), "已退出登录。", null, null, pending);
        });
        enterPage("profile");
    }

    /** Staggered entrance only when the screen kind actually changes, so a
     *  nickname/avatar save re-rendering the same profile does not replay it. */
    private void enterPage(String kind) {
        if (kind.equals(enteredKind)) return;
        enteredKind = kind;
        TravelUi.enterStagger(page);
    }

    private void pickAvatar(long accountId) {
        if (busy) return;
        // A save submitted before recreation may still be running;
        // a second pick would race its write and lose its outcome.
        if (retainedAvatarSave != null && retainedAvatarSave.isActive()) {
            showToast("正在保存头像，请稍候。");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        chooserAccount = accountId;
        try {
            startActivityForResult(intent, CHOOSE_AVATAR);
        } catch (ActivityNotFoundException unsupported) {
            chooserAccount = -1;
            showToast("当前设备没有可用的图片选择器。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CHOOSE_AVATAR) return;
        long accountId = chooserAccount;
        chooserAccount = -1;
        if (result != RESULT_OK || data == null || accountId < 0) return;
        Uri uri = data.getData();
        if (uri != null) {
            // A recreated activity is already refreshing; enqueue the
            // result behind that refresh. The outcome is retained
            // (#485) so rotation during the write cannot swallow the
            // failure (or success) notice.
            PendingAvatarSave pending = new PendingAvatarSave();
            retainedAvatarSave = pending;
            attachedAvatarSave = pending;
            avatarSaveStartedHere = true;
            pending.attach(avatarSaveWakeup);
            enqueue(() -> store.updateAvatar(accountId, uri), "头像已保存。", pending);
        }
    }

    private void submit(Work work, String successMessage) {
        if (busy) return;
        enqueue(work, successMessage);
    }

    private int pending;

    private void enqueue(Work work, String successMessage) {
        enqueue(work, successMessage, null, null, null);
    }

    private void enqueue(Work work, String successMessage,
                         PendingAvatarSave avatarSave) {
        enqueue(work, successMessage, avatarSave, null, null);
    }

    private void enqueue(Work work, String successMessage,
                         PendingAvatarSave avatarSave,
                         PendingGuestAuth guestAuth) {
        enqueue(work, successMessage, avatarSave, guestAuth, null);
    }

    private void enqueue(Work work, String successMessage,
                         PendingAvatarSave avatarSave,
                         PendingGuestAuth guestAuth,
                         PendingLogout logout) {
        enqueue(work, successMessage, avatarSave, guestAuth, logout, null);
    }

    private void enqueue(Work work, String successMessage,
                         PendingAvatarSave avatarSave,
                         PendingGuestAuth guestAuth,
                         PendingLogout logout,
                         PendingNicknameSave nicknameSave) {
        pending++;
        busy = true;
        setControlsEnabled(false);
        io.execute(() -> {
            String failure = null;
            AccountStore.Account account = null;
            Bitmap avatar = null;
            boolean avatarFailed = false;
            boolean refreshFailed = false;
            try {
                work.run();
            } catch (AccountStore.AccountException e) {
                failure = e.getMessage();
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Account operation failed", e);
                failure = "操作失败，请重试。";
            }
            try {
                account = store.getActiveAccount();
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not refresh local profile", e);
                refreshFailed = true;
            }
            if (account != null) {
                // The avatar is optional decoration for the redraw: its
                // re-read failing must not mask a save that already
                // landed, nor hide the profile itself (#236).
                try {
                    avatar = store.loadAvatar(account.id);
                } catch (IOException | AccountStore.AccountException | RuntimeException e) {
                    Log.w(TAG, "Could not reload avatar", e);
                    avatarFailed = true;
                }
            }
            AccountStore.Account current = account;
            Bitmap currentAvatar = avatar;
            boolean currentAvatarFailed = avatarFailed;
            boolean workFailed = failure != null;
            boolean profileRefreshFailed = refreshFailed;
            // Write result and refresh result stay separate (#236).
            String error = ProfileCard.resultMessage(
                    failure, successMessage, avatarFailed, refreshFailed);
            // The avatar outcome goes through the retained holder
            // (#485): whichever instance is alive shows it once,
            // even if this instance was destroyed by rotation.
            if (avatarSave != null) avatarSave.complete(!workFailed, error);
            // Same retained delivery for guest auth (#602).
            if (guestAuth != null) guestAuth.complete(!workFailed, error);
            // Same retained delivery for logout (#617).
            if (logout != null) logout.complete(!workFailed, error);
            // Same retained delivery for the nickname save (#632).
            if (nicknameSave != null)
                nicknameSave.complete(!workFailed, error);
            runOnUiThread(() -> {
                pending--;
                if (isDestroyed() || isFinishing()) {
                    if (currentAvatar != null) currentAvatar.recycle();
                    return;
                }
                // Only an explicit no-session read enters the login
                // form (#431): a failed session re-read keeps the
                // current page — profile, guest form, or loading —
                // with an in-place refresh retry, so a save that
                // just landed never looks like a logout. Guest
                // validation errors keep their typed fields too.
                switch (ProfileCard.pageAfterRefresh(current != null,
                        profileRefreshFailed, workFailed, showingGuest)) {
                    case PROFILE:
                        showProfile(current, currentAvatar, currentAvatarFailed);
                        break;
                    case GUEST:
                        captureGuestDraft();
                        showGuest(guestDraft.registration);
                        break;
                    case KEEP:
                        if (profileRefreshFailed) showRefreshRetry();
                        break;
                }
                busy = pending > 0;
                setControlsEnabled(!busy);
                if (error != null && avatarSave == null && guestAuth == null
                        && logout == null && nicknameSave == null)
                    showToast(error);
            });
        });
    }

    /**
     * In-place retry after the session re-read failed (#431): the
     * current page stays as it is, this button only re-reads. A
     * successful refresh rebuilds the page (profile or guest) and
     * the button goes with it; repeated failures replace, never
     * stack, the button.
     */
    private void showRefreshRetry() {
        View existing = page.findViewWithTag("refreshRetry");
        if (existing != null) page.removeView(existing);
        Button retry = new Button(this);
        retry.setTag("refreshRetry");
        retry.setText("个人资料刷新失败，点此重试");
        retry.setTextSize(16);
        TravelUi.soften(this, retry, TravelUi.PALE_BLUE, TravelUi.BLUE, 24);
        retry.setMinHeight(dp(52));
        retry.setOnClickListener(v -> {
            if (!busy) submit(() -> {}, null);
        });
        page.addView(retry, Math.min(1, page.getChildCount()), row());
    }

    private void setControlsEnabled(boolean enabled) {
        setControlsEnabled(page, enabled);
    }

    private void setControlsEnabled(ViewGroup parent, boolean enabled) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            // Busy disables the form, never the way out (#137).
            if ((child instanceof Button || child instanceof EditText || child.hasOnClickListeners())
                    && !"返回".equals(child.getContentDescription()))
                child.setEnabled(enabled);
            if (child instanceof ViewGroup) setControlsEnabled((ViewGroup) child, enabled);
        }
    }

    /** Small lake-gradient cover carrying the page title. */
    private void hero(String title) {
        LinearLayout banner = TravelUi.column(this);
        android.graphics.drawable.GradientDrawable cover = TravelUi.hero();
        cover.setCornerRadius(dp(24));
        banner.setBackground(cover);
        banner.setPadding(dp(22), dp(26), dp(22), dp(26));
        TextView heading = TravelUi.heading(this, title, 28);
        heading.setTextColor(TravelUi.WHITE);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(TravelUi.backButton(this, true, this::finish));
        titleRow.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        banner.addView(titleRow);
        LinearLayout.LayoutParams params = row();
        params.bottomMargin = dp(16);
        page.addView(banner, params);
    }

    /** Jump row inside a card: title left, › right. */
    private void addJumpRow(String label, View.OnClickListener handler) {
        LinearLayout rowView = new LinearLayout(this);
        rowView.setGravity(Gravity.CENTER_VERTICAL);
        rowView.setMinimumHeight(dp(54));
        rowView.setClickable(true);
        rowView.setFocusable(true);
        rowView.addView(TravelUi.text(this, label, 17, TravelUi.INK, false),
                new LinearLayout.LayoutParams(0, -2, 1));
        View arrow = new View(this);
        TravelUi.centerIcon(arrow, R.drawable.ico_chevron_end, TravelUi.SECONDARY);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        rowView.addView(arrow, new LinearLayout.LayoutParams(dp(16), dp(20)));
        rowView.setOnClickListener(handler);
        form.addView(rowView, new LinearLayout.LayoutParams(-1, -2));
    }

    private EditText field(String hint, int inputType, int limit) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setInputType(inputType);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        edit.setTextSize(16);
        edit.setTextColor(TravelUi.INK);
        edit.setHintTextColor(TravelUi.SECONDARY);
        edit.setBackground(TravelUi.outline(this, 0xffeef5f4, 16));
        edit.setPadding(dp(16), dp(14), dp(16), dp(14));
        edit.setMinHeight(dp(56));
        form.addView(edit, row());
        return edit;
    }

    private void addText(String value, int size) {
        TextView text = TravelUi.text(this, value, size, TravelUi.SECONDARY, false);
        form.addView(text, row());
    }

    private void addButton(String label, boolean primary, View.OnClickListener handler) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(16);
        if (primary) button.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        TravelUi.soften(this, button, primary ? TravelUi.BLUE : TravelUi.PALE_BLUE,
                primary ? TravelUi.WHITE : TravelUi.BLUE, 24);
        button.setMinHeight(dp(52));
        button.setOnClickListener(handler);
        form.addView(button, row());
    }

    private LinearLayout.LayoutParams row() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(12);
        return params;
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private interface Work {
        void run() throws AccountStore.AccountException, IOException;
    }
}
