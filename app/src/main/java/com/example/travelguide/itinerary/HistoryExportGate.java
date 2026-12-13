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
 * the page resumes and any earlier transfer finishes (#804). The same
 * hold covers a failed preparation. A finishing page skips this gate:
 * the activity drops the result before consulting it.
 */
final class HistoryExportGate {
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
    void prepared() {
        held = true;
    }

    /** Whether a handoff is owed across recreation. */
    boolean held() {
        return held;
    }

    /**
     * Preparation, resume and transfer completion can arrive in any
     * order. Release once, only on an idle foreground page (#804).
     */
    boolean consumeIfReady(boolean occupied) {
        if (!resumed || !held || occupied) return false;
        held = false;
        return true;
    }
}
