package com.example.travelguide.itinerary;

/**
 * Decision for saving a history route edit, kept pure so it is
 * host-testable. The write is a compare-and-swap against the route the
 * page loaded ({@code expectedJson}); but rotation during a queued save
 * can leave the recreated page holding that stale baseline after the
 * original write already landed (#254). If the store already holds
 * exactly the proposed route, that save succeeded -- report it, do not
 * CAS the same content against the old baseline and call the zero-row
 * update a failure. A different stored route is a real conflict, and a
 * saved day layout freezes the route regardless (#96).
 */
final class HistoryRouteSave {
    private HistoryRouteSave() {}

    enum Decision { WRITE, ALREADY_SAVED, CONFLICT, READ_ONLY }

    static Decision decide(boolean frozen, String storedJson,
            String expectedJson, String proposedJson) {
        if (frozen) return Decision.READ_ONLY;
        if (proposedJson != null && proposedJson.equals(storedJson))
            return Decision.ALREADY_SAVED;
        if (expectedJson != null && expectedJson.equals(storedJson))
            return Decision.WRITE;
        return Decision.CONFLICT;
    }
}
