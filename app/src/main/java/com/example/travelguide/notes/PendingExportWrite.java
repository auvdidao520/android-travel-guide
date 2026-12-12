package com.example.travelguide.notes;

/**
 * A note export whose write to the user-chosen file may outlive the
 * {@link TravelNotesActivity} instance that started it. Pure Java so
 * the delivery rules can be host-tested without Android, mirroring
 * {@link PendingNoteImport}.
 *
 * <p>The write itself is never re-run by a recreated instance, and
 * the target file is never deleted on the user's behalf: the single
 * write's outcome is retained here (the activity keeps the instance
 * in a static field across recreation) and delivered exactly once to
 * whichever instance is alive when it lands, so rotating during the
 * write no longer swallows the "file may be incomplete" warning
 * (issue #453). If the process dies first, nothing is retained and
 * the recreated page says the outcome is unconfirmed rather than
 * guessing.
 */
final class PendingExportWrite {
    private Boolean outcome;
    private boolean consumed;
    private Runnable wakeup;

    /** Wake {@code listener} when the outcome lands (or at once, if it already has). */
    void attach(Runnable listener) {
        Runnable wake;
        synchronized (this) {
            wakeup = listener;
            wake = outcome != null && !consumed ? listener : null;
        }
        if (wake != null) wake.run();
    }

    /** The destroyed instance stops receiving wakeups; the outcome stays retained. */
    void detach(Runnable listener) {
        synchronized (this) {
            if (wakeup == listener) wakeup = null;
        }
    }

    /** Record the single write's outcome; later calls never overwrite it. */
    void complete(boolean success) {
        Runnable wake;
        synchronized (this) {
            if (outcome != null) return;
            outcome = success;
            wake = consumed ? null : wakeup;
        }
        if (wake != null) wake.run();
    }

    synchronized Boolean outcome() {
        return outcome;
    }

    synchronized boolean isConsumed() {
        return consumed;
    }

    /** Claim delivery of the outcome; only the first claimant shows it. */
    synchronized boolean tryConsume() {
        if (outcome == null || consumed) return false;
        consumed = true;
        return true;
    }
}
