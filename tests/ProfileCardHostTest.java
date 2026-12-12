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

        // Issue #683: a legacy nickname of only full-width spaces
        // (U+3000, Chinese IME) is invisible blank, exactly like
        // ASCII spaces: the card falls back to the username for
        // both title and default-avatar glyph instead of showing
        // a blank name and a blank glyph. Surrounding full-width
        // spaces around a real name are trimmed the same way.
        ProfileCard wideBlank = ProfileCard.of("\u3000\u3000", "ming01", false);
        check("full-width blank title", "ming01", wideBlank.title);
        check("full-width blank glyph", "m", wideBlank.glyph);
        check("full-width blank signedIn", true, wideBlank.signedIn);
        ProfileCard widePadded = ProfileCard.of("\u3000小明\u3000", "ming01", false);
        check("full-width padded title", "小明", widePadded.title);
        check("full-width padded glyph", "小", widePadded.glyph);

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

        // Issue #236: a profile save that already landed must not be masked
        // by the avatar re-read failing while the page redraws. The write
        // result and the refresh result are separate messages: success is
        // reported as success (with the avatar note appended), a failed
        // write still reports the write failure, and a refresh failure
        // with no write result still asks for a retry.
        check("saved despite avatar read failure",
            "昵称已保存。头像暂时无法读取，已显示默认头像。",
            ProfileCard.resultMessage(null, "昵称已保存。", true, false));
        check("saved and avatar read fine", "昵称已保存。",
            ProfileCard.resultMessage(null, "昵称已保存。", false, false));
        check("saved despite profile refresh failure",
            "头像已保存。个人资料刷新失败，可点重试刷新。",
            ProfileCard.resultMessage(null, "头像已保存。", false, true));
        check("write failure wins", "昵称不能为空。",
            ProfileCard.resultMessage("昵称不能为空。", null, true, true));
        check("refresh failure alone", "暂时无法读取个人资料，请重试。",
            ProfileCard.resultMessage(null, null, false, true));
        check("avatar failure alone",
            "头像暂时无法读取，已显示默认头像。",
            ProfileCard.resultMessage(null, null, true, false));
        check("nothing to report", null,
            ProfileCard.resultMessage(null, null, false, false));

        // Issue #431: nickname saved, then the session re-read threw
        // once — the account page fell into the login form as if
        // signed out, though the session was never gone. Only an
        // explicit no-session read may show the guest form; a failed
        // re-read keeps the current page (profile, guest form, or
        // loading) with a retry, whatever the write outcome was.
        check("account read -> profile", ProfileCard.Page.PROFILE,
            ProfileCard.pageAfterRefresh(true, false, false, false));
        check("save ok + refresh failed keeps profile", ProfileCard.Page.KEEP,
            ProfileCard.pageAfterRefresh(false, true, false, false));
        check("save failed + refresh failed keeps profile", ProfileCard.Page.KEEP,
            ProfileCard.pageAfterRefresh(false, true, true, false));
        check("login ok + refresh failed keeps form", ProfileCard.Page.KEEP,
            ProfileCard.pageAfterRefresh(false, true, false, true));
        check("initial load + refresh failed keeps loading", ProfileCard.Page.KEEP,
            ProfileCard.pageAfterRefresh(false, true, false, false));
        check("explicit no session -> guest", ProfileCard.Page.GUEST,
            ProfileCard.pageAfterRefresh(false, false, false, false));
        check("guest validation error keeps form", ProfileCard.Page.KEEP,
            ProfileCard.pageAfterRefresh(false, false, true, true));
        check("saved + refresh failed message keeps save success",
            "昵称已保存。个人资料刷新失败，可点重试刷新。",
            ProfileCard.resultMessage(null, "昵称已保存。", false, true));

        System.out.println("ProfileCardHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (!java.util.Objects.equals(expected, actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
