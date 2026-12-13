package com.example.travelguide;

import java.util.HashMap;
import java.util.Map;

/**
 * One in-flight notebook launch from 「我的」 at a time (issue #258).
 * The per-record 「打开游记」 action has no trigger view to disable
 * while saved pins load, so a quick double tap launched two identical
 * pages. Pure state, host-testable: the first attempt proceeds,
 * further attempts are refused until the launch finishes, and
 * finishing re-arms the next tap. UI-thread confined by the caller.
 *
 * <p>The keyed form gates one in-flight request per record (#481):
 * double-tapping the same saved place's map entry queued a second
 * read whose deferred delivery reopened the map after the user
 * pressed back. A tap on an in-flight key reuses its read and
 * selects it again if the user changed their mind (#784).
 *
 * <p>Across entries there is one pending launch (#627): the
 * saved-map and notebook entries each deferred into their own
 * queue, so tapping map then notes, switching tab while both
 * reads landed, and returning launched both pages from a single
 * resume. Each accepted tap claims the launch order; only the
 * last tap's outcome may launch (at once or deferred), and a
 * superseded outcome releases its gate instead of launching.
 * UI-thread confined.
 */
final class ProfileLaunchGate {
    private boolean inFlight;
    private final Map<String, Long> inFlightKeys = new HashMap<>();

    /** True for the attempt that may proceed; false while one is pending. */
    boolean tryBegin() {
        if (inFlight) return false;
        inFlight = true;
        return true;
    }

    /** The pending launch landed or was abandoned; allow the next tap. */
    void finish() {
        inFlight = false;
    }

    /**
     * Select this entry in the shared launch order. Return the new
     * claim to read, or zero to reuse the one read already running.
     * The two entry types keep separate keys even for identical ids.
     */
    long beginLaunch(String key, ProfileLaunchGate order) {
        Long existing = inFlightKeys.get(key);
        if (existing != null) {
            // A → A keeps any deferred A. A → B → A instead drops
            // deferred B and lets the in-flight A deliver (#784).
            if (!order.isLatestLaunch(existing)) {
                order.dropPendingLaunch();
                order.latestClaim = existing;
            }
            return 0;
        }
        long claim = order.claimLaunch();
        inFlightKeys.put(key, claim);
        return claim;
    }

    /** The request for {@code key} landed or was dropped; re-arm it. */
    void finish(String key) {
        inFlightKeys.remove(key);
    }

    /** Whether {@code key}'s request is still undelivered (#838). */
    boolean inFlight(String key) {
        return inFlightKeys.containsKey(key);
    }

    /** The claim of {@code key}'s in-flight request, or 0 (#838). */
    long claimOf(String key) {
        Long claim = inFlightKeys.get(key);
        return claim == null ? 0 : claim;
    }

    // Reselecting an earlier read can move latestClaim backwards;
    // a new claim must never reuse a still-pending read's id.
    private long nextClaim;
    private long latestClaim;
    private Runnable pendingDeliver;
    private Runnable pendingRelease;

    /**
     * An accepted tap claims the launch order (#627), superseding
     * any launch still deferred from an earlier tap: that outcome
     * is released, never launched over the newer tap's target.
     */
    long claimLaunch() {
        dropPendingLaunch();
        latestClaim = ++nextClaim;
        return latestClaim;
    }

    /** Whether {@code claim} is still the last tap's claim. */
    boolean isLatestLaunch(long claim) {
        return claim == latestClaim;
    }

    /**
     * Defer {@code claim}'s launch until resume. A claim that is
     * no longer the latest is released at once and never stored;
     * storing replaces any earlier deferred launch the same way,
     * so the slot holds at most one pending page.
     */
    void deferLaunch(long claim, Runnable deliver, Runnable release) {
        if (!isLatestLaunch(claim)) {
            if (release != null) release.run();
            return;
        }
        dropPendingLaunch();
        pendingDeliver = deliver;
        pendingRelease = release;
    }

    /** The one deferred launch to run on resume, or null; taken once. */
    Runnable takePendingLaunch() {
        Runnable deliver = pendingDeliver;
        pendingDeliver = null;
        pendingRelease = null;
        return deliver;
    }

    /** Release and forget any deferred launch without launching it. */
    void dropPendingLaunch() {
        Runnable release = pendingRelease;
        pendingDeliver = null;
        pendingRelease = null;
        if (release != null) release.run();
    }
}
