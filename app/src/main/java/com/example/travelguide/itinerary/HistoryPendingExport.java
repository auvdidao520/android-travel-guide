package com.example.travelguide.itinerary;

/**
 * A history export the user started whose file is still being
 * prepared, before the system picker has opened. Pure Java so the
 * ownership rules can be host-tested without Android.
 *
 * <p>The trip id is saved with the activity state, so when rotation
 * recreates {@link ItineraryHistoryActivity} during preparation, the
 * new instance re-prepares the same export and opens the picker
 * instead of silently swallowing the tap (issue #342). Once the
 * payload is prepared, the pending payload itself takes over as the
 * saved state, as before.
 */
final class HistoryPendingExport {
    final long tripId;

    private HistoryPendingExport(long tripId) {
        this.tripId = tripId;
    }

    /** Record a started export preparation; null when there is no trip. */
    static HistoryPendingExport begin(long tripId) {
        return create(tripId);
    }

    /** Recreate from saved activity state, sanitised the same way. */
    static HistoryPendingExport restore(long tripId) {
        return create(tripId);
    }

    private static HistoryPendingExport create(long tripId) {
        if (tripId <= 0) return null;
        return new HistoryPendingExport(tripId);
    }

    /** Whether this export targets the given history trip. */
    boolean belongsTo(long id) {
        return tripId == id;
    }
}
