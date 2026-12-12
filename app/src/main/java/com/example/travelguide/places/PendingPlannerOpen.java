package com.example.travelguide.places;

/**
 * One user-requested 「AI 行程」 supplement open, from tap to outcome.
 * Pure Java so the interruption rules can be host-tested without
 * Android.
 *
 * <p>When this map holds fewer than three plannable places, opening
 * the picker first reads the saved places on a background thread.
 * Without this state, rotation during that read silently swallowed
 * the tap: the callback belonged to the destroyed page and saved
 * state held only the picker checks, so the recreated page showed
 * no picker and no restoring hint (issue #475). An unfinished
 * request rides in saved state (a boolean only), so the recreated
 * page re-reads and opens the picker once, or reports the failure.
 * A finished request -- picker shown or failure reported -- never
 * reopens, and resuming never auto-submits a plan.
 */
final class PendingPlannerOpen {
    private boolean pending;
    private boolean inFlight;

    /** The user tapped 「AI 行程」 and the picker needs supplementing. */
    void request() {
        if (!inFlight) pending = true;
    }

    /** Recreate from saved state: an unfinished request is pending. */
    void restore(boolean savedPending) {
        pending = savedPending;
        inFlight = false;
    }

    /**
     * Start the supplement read. Returns true exactly once per
     * request until it finishes or the page is recreated.
     */
    boolean tryStart() {
        if (!pending || inFlight) return false;
        pending = false;
        inFlight = true;
        return true;
    }

    /** Picker shown or failure reported: nothing left to resume. */
    void finished() {
        pending = false;
        inFlight = false;
    }

    /** Whether saved state must carry this request across recreation. */
    boolean savedPending() {
        return pending || inFlight;
    }
}
