package com.example.travelguide.places;

import java.util.function.Consumer;

/**
 * Owns the single 「我的位置」 dot so an explicit location failure can
 * remove it instead of leaving the previous fix masquerading as the new
 * result (#156). Only this dot is held here; pin and trip markers are
 * managed elsewhere and are never touched by {@link #clear()}.
 */
final class LocationMarkerState<M> {
    private final Consumer<? super M> remover;
    private M current;

    LocationMarkerState(Consumer<? super M> remover) {
        this.remover = remover;
    }

    M current() {
        return current;
    }

    /** Shows {@code next}, removing the previous dot if there was one. */
    void replace(M next) {
        M previous = current;
        current = next;
        if (previous != null && previous != next) remover.accept(previous);
    }

    /** Removes the dot after an explicit failure; a no-op if none is shown. */
    void clear() {
        M previous = current;
        current = null;
        if (previous != null) remover.accept(previous);
    }

    /** Drops the reference on map teardown, where the map removes its own overlays. */
    void forget() {
        current = null;
    }
}
