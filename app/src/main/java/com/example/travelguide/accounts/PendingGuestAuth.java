package com.example.travelguide.accounts;

/**
 * A guest sign-in/registration whose background write may outlive
 * the {@link AccountActivity} instance that submitted it. Pure Java
 * so the delivery rules can be host-tested without Android,
 * mirroring the avatar-save outcome.
 *
 * <p>The operation itself is never re-run by a recreated instance:
 * the password is not retained anywhere, and the first run may
 * already have created the account and session. Instead the single
 * run's outcome (success plus the exact message the original page
 * would have shown) is retained here -- the activity keeps the
 * instance in a static field across recreation -- and delivered
 * exactly once to whichever instance is alive when it lands, so a
 * rotation during registration refreshes the recreated page to the
 * real session on success, and keeps its form with the failure
 * shown otherwise, instead of leaving it on the registration form
 * while already signed in (issue #602). If the process dies first,
 * nothing is retained and the recreated page's own session re-read
 * settles the state: registration writes the account and session in
 * one transaction, so it shows either the profile or the form.
 */
final class PendingGuestAuth {
    private boolean finished;
    private boolean succeeded;
    private String message;
    private boolean consumed;
    private Runnable wakeup;

    /** Wake {@code listener} when the outcome lands (or at once, if it already has). */
    void attach(Runnable listener) {
        Runnable wake;
        synchronized (this) {
            wakeup = listener;
            wake = finished && !consumed ? listener : null;
        }
        if (wake != null) wake.run();
    }

    /** The destroyed instance stops receiving wakeups; the outcome stays retained. */
    void detach(Runnable listener) {
        synchronized (this) {
            if (wakeup == listener) wakeup = null;
        }
    }

    /** Record the single run's outcome; later calls never overwrite it. */
    void complete(boolean success, String resultMessage) {
        Runnable wake;
        synchronized (this) {
            if (finished) return;
            finished = true;
            succeeded = success;
            message = resultMessage;
            wake = consumed ? null : wakeup;
        }
        if (wake != null) wake.run();
    }

    synchronized boolean isFinished() {
        return finished;
    }

    synchronized boolean succeeded() {
        return succeeded;
    }

    synchronized String message() {
        return message;
    }

    synchronized boolean isConsumed() {
        return consumed;
    }

    /** Still running, or finished but not yet shown: no second submit yet. */
    synchronized boolean isActive() {
        return !consumed;
    }

    /** Claim delivery of the outcome; only the first claimant shows it. */
    synchronized boolean tryConsume() {
        if (!finished || consumed) return false;
        consumed = true;
        return true;
    }
}
