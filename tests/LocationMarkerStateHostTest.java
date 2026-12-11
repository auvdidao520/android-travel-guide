package com.example.travelguide.places;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #156: after a successful fix drew the blue dot,
 * a later explicit location failure only showed a toast and left the old
 * dot titled 「我的位置」, masquerading as the new result. The panel now
 * owns the dot through this state and clears it on failure; other map
 * markers are not held here and stay untouched.
 */
public final class LocationMarkerStateHostTest {
    private static int cases;

    public static void main(String[] args) {
        List<String> removed = new ArrayList<>();
        LocationMarkerState<String> marker = new LocationMarkerState<>(removed::add);

        // No successful fix yet: a failure has nothing to remove.
        marker.clear();
        equal(List.of(), removed);
        equal(null, marker.current());
        cases++;

        // First success shows the dot without removing anything.
        marker.replace("dot-1");
        equal("dot-1", marker.current());
        equal(List.of(), removed);
        cases++;

        // Explicit failure after success removes the stale dot (#156).
        marker.clear();
        equal(null, marker.current());
        equal(List.of("dot-1"), removed);
        cases++;

        // Clearing again (repeated failure) does not remove twice.
        marker.clear();
        equal(List.of("dot-1"), removed);
        cases++;

        // A later success restores a normal dot.
        marker.replace("dot-2");
        equal("dot-2", marker.current());
        equal(List.of("dot-1"), removed);
        cases++;

        // Success over success replaces: only the previous dot is removed.
        marker.replace("dot-3");
        equal("dot-3", marker.current());
        equal(List.of("dot-1", "dot-2"), removed);
        cases++;

        // Map teardown forgets the dot without calling remove on a dying map,
        // and a failure arriving afterwards must not remove the forgotten dot.
        marker.forget();
        equal(null, marker.current());
        marker.clear();
        equal(List.of("dot-1", "dot-2"), removed);
        cases++;

        System.out.println("LocationMarkerStateHostTest PASS " + cases + " cases");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
