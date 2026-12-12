package com.example.travelguide.accounts;

/**
 * An avatar save whose background image read/write may outlive the
 * {@link AccountActivity} instance that submitted it. Pure Java so
 * the delivery rules can be host-tested without Android, mirroring
 * the notes import outcome.
 *
 * <p>The save itself is never re-run by a recreated instance: the
 * first run may already have written the image, and neither reading
 * nor writing it again is needed to recover the notice. Instead the
 * single run's outcome (success plus the exact message the original
 * page would have shown) is retained here -- the activity keeps the
 * instance in a static field across recreation -- and delivered
 * exactly once to whichever instance is alive when it lands, so a
 * rotation during the save no longer swallows the failure (or the
 * success) notice (issue #485). If the process dies first, nothing
 * is retained and the recreated page says the outcome is
 * unconfirmed rather than guessing or re-saving.
 */
final class PendingAvatarSave {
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

    /** Still running, or finished but not yet shown: no second pick yet. */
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
