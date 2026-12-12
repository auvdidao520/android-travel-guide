package com.example.travelguide.accounts;

/**
 * Display decision for the 「我的」 profile card (issue #60), kept pure so
 * it is host-testable: the activity reads the active account and avatar
 * from {@link AccountStore} off-thread and renders exactly this state.
 * Signed out never carries a previous account's name or photo.
 */
public final class ProfileCard {
    public final boolean signedIn;
    public final String title;
    public final String subtitle;
    public final String action;
    /** Default-avatar glyph shown when there is no photo. */
    public final String glyph;
    public final boolean showPhoto;
    /** Account read failed; distinct from a confirmed signed-out state (#235). */
    public final boolean unavailable;

    private ProfileCard(boolean signedIn, String title, String subtitle,
                        String action, String glyph, boolean showPhoto) {
        this(signedIn, title, subtitle, action, glyph, showPhoto, false);
    }

    private ProfileCard(boolean signedIn, String title, String subtitle,
                        String action, String glyph, boolean showPhoto,
                        boolean unavailable) {
        this.signedIn = signedIn;
        this.title = title;
        this.subtitle = subtitle;
        this.action = action;
        this.glyph = glyph;
        this.showPhoto = showPhoto;
        this.unavailable = unavailable;
    }

    /**
     * The account store could not be read (#235). Never presented as
     * 未登录： a still-valid local session must not look logged out, and
     * no previous nickname/avatar is carried into this state.
     */
    public static ProfileCard unavailable() {
        return new ProfileCard(false, "账号暂时无法读取",
                "本机账号未退出，请稍后重试。", "重试", "旅", false, true);
    }

    /**
     * @param nickname active account nickname, or null when signed out
     * @param username active account username, or null when signed out
     * @param hasAvatar whether an avatar bitmap was loaded for that account
     */
    public static ProfileCard of(String nickname, String username, boolean hasAvatar) {
        // strip(): a legacy nickname of only full-width spaces
        // (U+3000) is invisible blank and falls back to the
        // username for title and glyph alike (#683).
        String name = nickname == null ? "" : nickname.strip();
        String user = username == null ? "" : username.strip();
        if (user.isEmpty()) {
            return new ProfileCard(false, "未登录",
                    "行程和游记保存在此设备，无需登录。", "登录", "旅", false);
        }
        if (name.isEmpty()) name = user;
        String glyph = name.substring(0, name.offsetByCodePoints(0, 1));
        return new ProfileCard(true, name, "账号：" + user, "资料", glyph, hasAvatar);
    }

    /**
     * Message for one account operation plus the profile refresh that
     * redraws the page after it (issue #236). The write result and the
     * refresh result are reported separately: a save that already landed
     * stays a success even when the avatar re-read (or the whole profile
     * refresh) fails, so the user is not told to retry a save that
     * already happened. A failed write still reports only the write
     * failure; a refresh failure with no write result asks for a retry.
     *
     * @param workFailure failure of the operation itself, or null
     * @param successMessage success text for the operation, or null
     * @param avatarFailed the avatar bitmap could not be re-read
     * @param refreshFailed the active account could not be re-read
     * @return the message to show, or null when there is nothing to say
     */
    public static String resultMessage(String workFailure, String successMessage,
                                       boolean avatarFailed, boolean refreshFailed) {
        if (workFailure != null) return workFailure;
        if (successMessage != null) {
            if (avatarFailed) return successMessage + "头像暂时无法读取，已显示默认头像。";
            if (refreshFailed) return successMessage + "个人资料刷新失败，可点重试刷新。";
            return successMessage;
        }
        if (refreshFailed) return "暂时无法读取个人资料，请重试。";
        if (avatarFailed) return "头像暂时无法读取，已显示默认头像。";
        return null;
    }

    /** Which page the account screen shows after one operation. */
    public enum Page { PROFILE, GUEST, KEEP }

    /**
     * Page decision after an account operation plus its session
     * re-read (issue #431). Only an explicit no-session read shows
     * the guest form: a failed re-read says nothing about the
     * session, so the current page (profile, guest form, or the
     * loading state) stays, marked refresh-failed with a retry —
     * a nickname that just saved must not look like a logout. A
     * guest-side validation error likewise keeps the form and its
     * typed fields; every other confirmed no-session outcome
     * (logout, a save against a gone session) goes to guest.
     */
    public static Page pageAfterRefresh(boolean hasAccount, boolean refreshFailed,
                                        boolean workFailed, boolean showingGuest) {
        if (hasAccount) return Page.PROFILE;
        if (refreshFailed) return Page.KEEP;
        if (!workFailed || !showingGuest) return Page.GUEST;
        return Page.KEEP;
    }
}
