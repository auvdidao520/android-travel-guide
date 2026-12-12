package com.example.travelguide.places;

/**
 * One user-requested 「回到我的位置」 fix, from tap to outcome. Pure
 * Java so the interruption rules can be host-tested without Android.
 *
 * <p>Pausing the map cancels the in-flight locator request. Without
 * this state, rotation during a fix silently swallowed it: the
 * pending flag was consumed when the request started and saved state
 * held nothing, so the recreated panel neither continued nor said
 * anything (issue #343). An interrupted request becomes pending
 * again and rides in saved state (a boolean only, never a
 * coordinate), so the recreated panel resumes the same one fix. A
 * finished request -- found or unavailable -- never restarts.
 */
final class PendingLocate {
    private boolean pending;
    private boolean inFlight;

    /** The user asked for a fix (permission already granted). */
    void request() {
        if (!inFlight) pending = true;
    }

    /** Recreate from saved state: an interrupted request is pending. */
    void restore(boolean savedPending) {
        pending = savedPending;
        inFlight = false;
    }

    /**
     * Start the pending request if the map can show its result.
     * Returns true exactly once per request until it finishes or is
     * interrupted.
     */
    boolean tryStart(boolean ready) {
        if (!pending || inFlight || !ready) return false;
        pending = false;
        inFlight = true;
        return true;
    }

    /** The fix arrived or failed explicitly: nothing left to resume. */
    void finished() {
        pending = false;
        inFlight = false;
    }

    /**
     * The map paused and cancelled the locator: an in-flight request
     * the user never cancelled becomes pending again, so resuming --
     * in this panel or a recreated one -- continues it.
     */
    void interrupted() {
        if (inFlight) {
            inFlight = false;
            pending = true;
        }
    }

    /** Whether saved state must carry this request across recreation. */
    boolean savedPending() {
        return pending || inFlight;
    }
}
