package com.example.travelguide.itinerary;

/**
 * Which planner a chat request enters, decided once from the build-time
 * endpoint configuration so the priority is explicit and host-testable
 * instead of being implied by branch order inside the Activity.
 */
enum PlannerEntry {
    /** New automatic-drawing entry ({@code ovsaPlanTripUrl}): road-evidence
     *  header on submit and the finished draft is handed to the travel map. */
    PLAN_TRIP,
    /** Legacy receipt entry ({@code ovsaMapDraftUrl} + {@code ovsaAsyncMapDraft}). */
    ASYNC_MAP_DRAFT,
    /** Legacy synchronous map draft ({@code ovsaMapDraftUrl} only). */
    MAP_DRAFT,
    /** Original text plan ({@code ovsaItineraryUrl}); also the no-endpoint case,
     *  which the composer rejects before a request is made. */
    TEXT;

    /**
     * Longest preference this entry accepts, in characters. The draft
     * entries take a 240-character goal (plan-trip contract and the map
     * draft client agree); only the legacy text entry is capped at 120.
     * The composer must not silently truncate at the smaller limit when
     * a draft entry will receive the text (#213).
     */
    int preferenceLimit() {
        return this == TEXT ? 120 : 240;
    }

    /**
     * Fewest stops this entry accepts (#728). The new plan-trip
     * contract is 1-3 stops, so its picker opens at one; every
     * legacy entry keeps the three-stop contract it always had.
     * The cap is three for all entries.
     */
    int minStops() {
        return this == PLAN_TRIP ? 1 : 3;
    }

    static PlannerEntry decide(String planTripUrl, String mapDraftUrl, boolean asyncMapDraft) {
        boolean planTrip = configured(planTripUrl);
        boolean mapDraft = configured(mapDraftUrl);
        // The new automatic-drawing entry wins whenever it is configured,
        // even if a legacy receipt configuration was kept from an older
        // build (#114): silently staying on the legacy entry would drop
        // the road-evidence header and the map handoff without any sign.
        // The legacy entries apply only when the new URL is unconfigured.
        if (planTrip) return PLAN_TRIP;
        if (mapDraft && asyncMapDraft) return ASYNC_MAP_DRAFT;
        if (mapDraft) return MAP_DRAFT;
        return TEXT;
    }

    private static boolean configured(String url) {
        return url != null && !url.trim().isEmpty();
    }
}
