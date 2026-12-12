package com.example.travelguide.itinerary;

/**
 * When a prepared history export may hand off to the system document
 * picker. Pure Java so the ordering rules can be host-tested without
 * Android.
 *
 * <p>Preparing an export reads the store on a background thread; the
 * user may meanwhile open another trip's map/days page, leaving the
 * history page paused but alive. Launching the picker then would drop
 * the system save UI over the new page for a different trip (issue
 * #242), so a handoff prepared while paused is held and released when
 * the history page resumes. The same hold covers a preparation
 * failure notice. A destroyed/finishing page never reaches this gate:
 * the activity drops the result before consulting it.
 */
final class HistoryExportGate {
    enum Decision { LAUNCH, HOLD }

    private boolean resumed;
    private boolean held;

    /** The history page came to the front. */
    void resumed() {
        resumed = true;
    }

    /** The history page left the front (another page opened over it). */
    void paused() {
        resumed = false;
    }

    /** Export preparation finished (payload ready or failed). */
    Decision prepared() {
        if (resumed) return Decision.LAUNCH;
        held = true;
        return Decision.HOLD;
    }

    /** Whether a handoff is currently held for the next resume. */
    boolean held() {
        return held;
    }

    /**
     * Called from the activity's resume: whether a held handoff may
     * launch now. Consumes the hold so it launches exactly once.
     */
    boolean consumeHeldOnResume() {
        if (!resumed || !held) return false;
        held = false;
        return true;
    }
}
