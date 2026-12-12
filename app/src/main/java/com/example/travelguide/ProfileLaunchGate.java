package com.example.travelguide;

import java.util.HashSet;
import java.util.Set;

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
 * pressed back. The same key is refused until its outcome is
 * delivered or dropped; a different key is a different request.
 */
final class ProfileLaunchGate {
    private boolean inFlight;
    private final Set<String> inFlightKeys = new HashSet<>();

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

    /** True when no request for {@code key} is already in flight. */
    boolean tryBegin(String key) {
        return inFlightKeys.add(key == null ? "" : key);
    }

    /** The request for {@code key} landed or was dropped; re-arm it. */
    void finish(String key) {
        inFlightKeys.remove(key == null ? "" : key);
    }
}
