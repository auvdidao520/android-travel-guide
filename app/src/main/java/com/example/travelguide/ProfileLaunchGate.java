package com.example.travelguide;

/**
 * One in-flight notebook launch from 「我的」 at a time (issue #258).
 * The per-record 「打开游记」 action has no trigger view to disable
 * while saved pins load, so a quick double tap launched two identical
 * pages. Pure state, host-testable: the first attempt proceeds,
 * further attempts are refused until the launch finishes, and
 * finishing re-arms the next tap. UI-thread confined by the caller.
 */
final class ProfileLaunchGate {
    private boolean inFlight;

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
}
