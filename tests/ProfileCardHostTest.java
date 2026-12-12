package com.example.travelguide.accounts;

/**
 * Regression for issue #60: the 「我的」 profile card was hardcoded to
 * 未登录/旅， so a signed-in account's real nickname and avatar never
 * showed, and signing out could not clear a previous account because
 * nothing was ever read. The card's display decision is pure logic:
 * given the active account (or none) and whether an avatar bitmap
 * exists, it decides title, subtitle, action label and avatar mode.
 */
public final class ProfileCardHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Signed out: default avatar glyph, login entry, device-local note.
        ProfileCard guest = ProfileCard.of(null, null, false);
        check("guest title", "未登录", guest.title);
        check("guest action", "登录", guest.action);
        check("guest glyph", "旅", guest.glyph);
        check("guest photo", false, guest.showPhoto);
        check("guest signedIn", false, guest.signedIn);
        if (!guest.subtitle.contains("无需登录"))
            throw new AssertionError("guest subtitle must say no login needed: " + guest.subtitle);
        cases++;

        // A stale avatar flag must not leak a previous account when signed out.
        ProfileCard stale = ProfileCard.of(null, null, true);
        check("stale photo hidden", false, stale.showPhoto);
        check("stale title", "未登录", stale.title);

        // Signed in with avatar: real nickname, photo, profile entry.
        ProfileCard photo = ProfileCard.of("小明", "ming01", true);
        check("photo title", "小明", photo.title);
        check("photo action", "资料", photo.action);
        check("photo shown", true, photo.showPhoto);
        check("photo signedIn", true, photo.signedIn);
        if (!photo.subtitle.contains("ming01"))
            throw new AssertionError("subtitle must name the account: " + photo.subtitle);
        cases++;

        // Signed in without avatar: default icon is the nickname initial.
        ProfileCard initial = ProfileCard.of("阿珍", "zhen", false);
        check("initial glyph", "阿", initial.glyph);
        check("initial photo", false, initial.showPhoto);
        check("initial title", "阿珍", initial.title);

        // Blank nickname falls back to the username, never to 未登录.
        ProfileCard blank = ProfileCard.of("  ", "ming01", false);
        check("blank title", "ming01", blank.title);
        check("blank glyph", "m", blank.glyph);
        check("blank signedIn", true, blank.signedIn);

        // Emoji nickname: glyph is one whole code point, not half a pair.
        ProfileCard emoji = ProfileCard.of("🚲骑手", "rider", false);
        check("emoji glyph", "🚲", emoji.glyph);

        // Issue #235: a transient account-read failure is not a logout.
        // It must not reuse the signed-out card (未登录/登录）; it offers
        // a retry instead and carries no previous account's identity.
        ProfileCard unavailable = ProfileCard.unavailable();
        check("unavailable signedIn", false, unavailable.signedIn);
        check("unavailable flag", true, unavailable.unavailable);
        check("guest not unavailable", false, guest.unavailable);
        check("photo not unavailable", false, photo.unavailable);
        if ("未登录".equals(unavailable.title) || "登录".equals(unavailable.action))
            throw new AssertionError("unavailable must differ from signed out: "
                + unavailable.title + "/" + unavailable.action);
        check("unavailable action", "重试", unavailable.action);
        check("unavailable photo", false, unavailable.showPhoto);

        System.out.println("ProfileCardHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (!expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
