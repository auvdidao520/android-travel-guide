package com.example.travelguide.itinerary;

import java.util.Objects;

/**
 * Whether a stored history row is the very save an operation id claims
 * to retry. Pure Java so the identity rules can be host-tested without
 * Android.
 *
 * <p>Request/snapshot text alone is not identity: replacing a stop with
 * a same-named place keeps every displayed name while changing the
 * route's ids and coordinates, and the first save's receipt must not
 * vouch for that different route as 已保存 (issue #163). The route
 * therefore compares too — except when the stored route was edited in
 * history after the save landed ({@code storedRouteEdited}), where the
 * row is still this save, just edited since, and a retry of the
 * original content must not conflict with its own row.
 *
 * <p>With the route unchanged, the snapshot's transport lines are not
 * identity either (issue #192): a road result landing after the save
 * re-labels a leg (路线待查询 -> 高德约 7 分钟), or gives a label to a
 * leg that had none when saved, without the user editing any stop.
 * Judging that display update a conflict forced a fail-then-retry that
 * inserted a duplicate history row for the same trip. Stop and tip
 * lines still compare exactly, and a plan without a route keeps its
 * snapshot as its only identity, transport lines included.
 */
final class ItinerarySaveIdentity {
    private ItinerarySaveIdentity() { }

    // Only live work may block the next submission (#824). A saved-state
    // fingerprint alone is not a running write after process death.
    static boolean canSubmit(boolean loading, boolean writing, boolean reconciling) {
        return !loading && !writing && !reconciling;
    }

    /** Save/edit controls as one render must show them. */
    record Control(String saveLabel, boolean saveEnabled, boolean editVisible) {}

    /**
     * Control state for the plan whose fingerprint is {@code current},
     * derived from the save operation itself rather than from a captured
     * button instance: render() rebuilds the controls (road rows syncing
     * on return, #251), so a re-render during the write must still show
     * 保存中 with editing closed, and a re-render after it must show
     * 已保存. {@code saving} is the fingerprint this instance is writing
     * now; a merely pending fingerprint from before recreation only
     * disables save while {@code reconciling} checks the store.
     */
    static Control control(String current, String saved, String saving,
            boolean reconciling, boolean hasDraftRevision) {
        boolean alreadySaved = current != null && current.equals(saved);
        boolean inFlight = current != null && current.equals(saving);
        return new Control(
            alreadySaved ? "已保存" : inFlight ? "保存中…" : "保存行程",
            !alreadySaved && !inFlight && !reconciling,
            hasDraftRevision && !alreadySaved && !inFlight);
    }

    static boolean matches(String preferences, String snapshot, boolean demo, String routeJson,
            String storedPreferences, String storedSnapshot, boolean storedDemo,
            String storedRouteJson, boolean storedRouteEdited) {
        if (!Objects.equals(preferences, storedPreferences) || demo != storedDemo) {
            return false;
        }
        if (routeJson != null && routeJson.equals(storedRouteJson)) {
            return withoutTransportLines(snapshot).equals(withoutTransportLines(storedSnapshot));
        }
        return Objects.equals(snapshot, storedSnapshot)
                && (storedRouteEdited || Objects.equals(routeJson, storedRouteJson));
    }

    /**
     * The snapshot with its transport lines dropped. The snapshot is
     * plain text (row kinds are not stored), so a transport line is
     * recognised by the exact label shapes the session produces
     * (建议步行/打车/公共交通, optionally followed by " · …"). This only
     * runs when both routes are present and identical, so a stop
     * legally named like a label (#113) is present under the same name
     * in both snapshots and dropping it from both changes nothing.
     */
    private static String withoutTransportLines(String snapshot) {
        if (snapshot == null) return "";
        StringBuilder text = new StringBuilder();
        for (String line : snapshot.split("\n", -1)) {
            if (isTransportLine(line)) continue;
            if (text.length() > 0) text.append('\n');
            text.append(line);
        }
        return text.toString();
    }

    private static boolean isTransportLine(String line) {
        for (String mode : new String[] {"建议步行", "建议打车", "建议公共交通"}) {
            if (line.equals(mode) || line.startsWith(mode + " · ")) return true;
        }
        return false;
    }
}
