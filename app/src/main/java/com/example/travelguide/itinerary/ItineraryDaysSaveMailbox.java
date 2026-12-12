package com.example.travelguide.itinerary;

/**
 * In-process mailbox for one accepted 分天安排 save (issue #496).
 * The write runs on a background thread; rotation meanwhile destroys
 * the page that tapped 「保存安排」, and delivering the result only to
 * that instance silently dropped the failure -- the restored page
 * showed the generic unsaved-draft hint as if no save had been
 * attempted.
 *
 * <p>The mailbox outlives the page instance: {@link #publish} hands
 * the outcome to the currently attached page for the same trip, or
 * holds it for that trip's next page to {@link #attach}. A page
 * whose read-back has not landed yet refuses the outcome, so the
 * mailbox keeps holding it across further recreations until a
 * loaded page can show it (#664) -- {@link #peek} lets a
 * load-failure page tell the result without consuming it.
 * Delivery happens exactly once and consuming never re-writes; the draft
 * itself still rides in saved state, so the restored page keeps it
 * and its save button is the retry entry. {@link #inFlight} tells a
 * restored page a save is still settling, so it stays busy instead
 * of starting a second, unconfirmed write. Pure Java so the
 * ownership rules are host-testable.
 */
final class ItineraryDaysSaveMailbox {
    /** Returns true when this page took the outcome. */
    interface Listener {
        boolean onOutcome(Outcome outcome);
    }

    static final class Outcome {
        final long tripId;
        final String draftJson;
        final String beforeStored;
        final String routeJson;
        final boolean success;
        final String message;

        Outcome(long tripId, String draftJson, String beforeStored,
                String routeJson, boolean success, String message) {
            this.tripId = tripId;
            this.draftJson = draftJson;
            this.beforeStored = beforeStored;
            this.routeJson = routeJson;
            this.success = success;
            this.message = message;
        }
    }

    private Listener listener;
    private Outcome held;
    private long inFlightTrip;

    /** A save the user confirmed started for {@code tripId}. */
    synchronized void begin(long tripId, String draftJson) {
        inFlightTrip = tripId;
    }

    /** Whether that trip's accepted save is still settling. */
    synchronized boolean inFlight(long tripId) {
        return tripId != 0 && inFlightTrip == tripId;
    }

    /**
     * The page that started the save stayed alive and handled the
     * result itself: clear the in-flight mark, hold nothing.
     */
    synchronized void settle(long tripId) {
        if (inFlightTrip == tripId) inFlightTrip = 0;
    }

    /** A page is showing: deliver any held outcome it accepts, once. */
    void attach(Listener next) {
        Outcome outcome;
        synchronized (this) {
            listener = next;
            outcome = held;
        }
        if (outcome != null && next != null && next.onOutcome(outcome)) {
            synchronized (this) {
                if (held == outcome) held = null;
            }
        }
    }

    /**
     * The held outcome for {@code tripId}, without consuming it:
     * a page that cannot apply it yet (read-back failed or still
     * in flight) can still tell the user the save result (#664).
     */
    synchronized Outcome peek(long tripId) {
        return held != null && held.tripId == tripId ? held : null;
    }

    /**
     * A page left (destroyed): stop delivering to it. Only the
     * leaving listener detaches -- rotation attaches the successor
     * before destroying the old page, and that successor must keep
     * receiving.
     */
    synchronized void detach(Listener leaving) {
        if (listener == leaving) listener = null;
    }

    /** The save settled: deliver now, or hold for the restored page. */
    void publish(Outcome outcome) {
        Listener target;
        synchronized (this) {
            if (inFlightTrip == outcome.tripId) inFlightTrip = 0;
            target = listener;
        }
        if (target == null || !target.onOutcome(outcome)) {
            synchronized (this) {
                held = outcome;
            }
        }
    }
}
