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

    private ProfileCard(boolean signedIn, String title, String subtitle,
                        String action, String glyph, boolean showPhoto) {
        this.signedIn = signedIn;
        this.title = title;
        this.subtitle = subtitle;
        this.action = action;
        this.glyph = glyph;
        this.showPhoto = showPhoto;
    }

    /**
     * @param nickname active account nickname, or null when signed out
     * @param username active account username, or null when signed out
     * @param hasAvatar whether an avatar bitmap was loaded for that account
     */
    public static ProfileCard of(String nickname, String username, boolean hasAvatar) {
        String name = nickname == null ? "" : nickname.trim();
        String user = username == null ? "" : username.trim();
        if (user.isEmpty()) {
            return new ProfileCard(false, "未登录",
                    "行程和游记保存在此设备，无需登录。", "登录", "旅", false);
        }
        if (name.isEmpty()) name = user;
        String glyph = name.substring(0, name.offsetByCodePoints(0, 1));
        return new ProfileCard(true, name, "账号：" + user, "资料", glyph, hasAvatar);
    }
}
