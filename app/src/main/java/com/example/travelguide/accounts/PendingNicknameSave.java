package com.example.travelguide.accounts;

/**
 * A nickname save whose background write may outlive the
 * {@link AccountActivity} instance that submitted it. Pure Java so
 * the delivery rules can be host-tested without Android, mirroring
 * the logout outcome (#617).
 *
 * <p>The save itself is never re-run by a recreated instance: the
 * first run may already have written the nickname. Instead the
 * single run's outcome (success plus the exact message the
 * original page would have shown, including a refresh failure
 * after a landed write) is retained here -- the activity keeps
 * the instance in a static field across recreation -- and
 * delivered exactly once to whichever instance is alive when it
 * lands, so a rotation during the save still tells the recreated
 * page whether it landed and lets it re-read the stored value
 * instead of leaving a draft that proves nothing (issue #632).
 * The account and the exact submitted input ride along so the
 * live page can tell the submitted draft -- which gives way to
 * the stored (normalised) value on success -- from a newer edit
 * typed after rotation, which must survive. If the process dies
 * first, nothing is retained and the recreated page's own
 * session re-read settles the state.
 */
final class PendingNicknameSave {
    final long accountId;
    final String submittedInput;
    private boolean finished;
    private boolean succeeded;
    private String message;
    private boolean consumed;
    private Runnable wakeup;

    PendingNicknameSave(long accountId, String submittedInput) {
        this.accountId = accountId;
        this.submittedInput = submittedInput;
    }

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

    /** Ignore UI callbacks already queued before the page handed off its snapshot. */
    synchronized boolean tryConsume(Runnable listener) {
        if (!finished || consumed || wakeup == null || wakeup != listener) return false;
        consumed = true;
        return true;
    }
}
