package com.example.travelguide.accounts;

/**
 * Regression for issue #215: filling in the local-account registration
 * form halfway and rotating the device recreated the page on the login
 * form with every field cleared, because only the avatar chooser state
 * was saved. The guest form's mode and its non-sensitive inputs
 * (username, nickname -- never the password) must survive recreation
 * so the recreated page reopens the same form with the same text.
 */
public final class GuestDraftHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Registration halfway: mode and both non-sensitive fields return.
        GuestDraft registering = GuestDraft.of(true, "auv01", "阿游");
        check(registering.registration, "registration mode survives recreation");
        check("auv01".equals(registering.username), "typed username survives recreation");
        check("阿游".equals(registering.nickname), "typed nickname survives recreation");
        cases++;

        // Login halfway keeps the username and stays on the login form.
        GuestDraft loggingIn = GuestDraft.of(false, "auv01", null);
        check(!loggingIn.registration, "login mode survives recreation");
        check("auv01".equals(loggingIn.username), "login username survives recreation");
        check("".equals(loggingIn.nickname), "login has no nickname to restore");
        cases++;

        // A fresh page (nothing typed, nothing saved) is a blank login.
        GuestDraft fresh = GuestDraft.of(false, null, null);
        check(!fresh.registration && fresh.username.isEmpty() && fresh.nickname.isEmpty(),
            "no saved draft means a blank login form");
        cases++;

        System.out.println("GuestDraftHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
