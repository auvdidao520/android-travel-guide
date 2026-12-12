package com.example.travelguide.accounts;

/**
 * The guest (login / registration) form's unsaved state. Pure Java so
 * the restore rules can be host-tested without Android.
 *
 * <p>Only the mode and the non-sensitive inputs are kept: the password
 * is never saved, and restoring never submits anything. Rotation
 * recreating {@link AccountActivity} mid-registration must reopen the
 * registration form with the typed username and nickname instead of
 * dropping back to a blank login form (issue #215).
 */
final class GuestDraft {
    final boolean registration;
    final String username;
    final String nickname;

    private GuestDraft(boolean registration, String username, String nickname) {
        this.registration = registration;
        this.username = username;
        this.nickname = nickname;
    }

    static GuestDraft of(boolean registration, String username, String nickname) {
        return new GuestDraft(registration,
                username == null ? "" : username,
                nickname == null ? "" : nickname);
    }
}
