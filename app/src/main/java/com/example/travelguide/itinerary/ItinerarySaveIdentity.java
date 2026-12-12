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
 */
final class ItinerarySaveIdentity {
    private ItinerarySaveIdentity() { }

    static boolean matches(String preferences, String snapshot, boolean demo, String routeJson,
            String storedPreferences, String storedSnapshot, boolean storedDemo,
            String storedRouteJson, boolean storedRouteEdited) {
        if (!Objects.equals(preferences, storedPreferences)
                || !Objects.equals(snapshot, storedSnapshot)
                || demo != storedDemo) {
            return false;
        }
        return storedRouteEdited || Objects.equals(routeJson, storedRouteJson);
    }
}
