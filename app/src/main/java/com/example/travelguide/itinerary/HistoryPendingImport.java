package com.example.travelguide.itinerary;

/**
 * A history-trip import whose background read/parse/save may outlive
 * the {@link ItineraryHistoryActivity} instance that started it. Pure
 * Java so the delivery rules can be host-tested without Android,
 * mirroring the note import's retained outcome (issue #400).
 *
 * <p>The import itself is never re-run by a recreated instance: the
 * first run may already have saved the trip, and importing again
 * would duplicate it. Instead the single run's outcome is retained
 * here (the activity keeps the instance in a static field across
 * recreation) and delivered exactly once to whichever instance is
 * alive when it lands, so rotating during the read no longer
 * swallows a failure (issue #450). If the process dies first,
 * nothing is retained and the recreated page says the outcome is
 * unconfirmed rather than guessing or re-importing.
 */
final class HistoryPendingImport {
    // SAVE_FAILED (#474): the file read and validated, the local
    // write did not; FAILED is the read itself failing.
    enum Outcome { SUCCESS, VERSION, TOO_LARGE, BAD_FILE, FAILED, SAVE_FAILED }

    private Outcome outcome;
    private boolean consumed;
    private Runnable wakeup;

    /**
     * Subscribe (or reclaim the subscription on resume). A ready
     * outcome wakes the listener synchronously. False means another
     * page has already consumed it: release this page's wait (#781).
     */
    boolean attach(Runnable listener) {
        Runnable wake;
        synchronized (this) {
            if (consumed) return false;
            wakeup = listener;
            wake = outcome != null ? listener : null;
        }
        if (wake != null) wake.run();
        return true;
    }

    /** The destroyed instance stops receiving wakeups; the outcome stays retained. */
    void detach(Runnable listener) {
        synchronized (this) {
            if (wakeup == listener) wakeup = null;
        }
    }

    /** Record the single run's outcome; later calls never overwrite it. */
    void complete(Outcome result) {
        Runnable wake;
        synchronized (this) {
            if (outcome != null) return;
            outcome = result;
            wake = consumed ? null : wakeup;
        }
        if (wake != null) wake.run();
    }

    synchronized Outcome outcome() {
        return outcome;
    }

    synchronized boolean isConsumed() {
        return consumed;
    }

    /** Claim delivery of the outcome; only the first claimant shows it. */
    synchronized boolean tryConsume() {
        if (outcome == null || consumed) return false;
        consumed = true;
        wakeup = null;
        return true;
    }
}
