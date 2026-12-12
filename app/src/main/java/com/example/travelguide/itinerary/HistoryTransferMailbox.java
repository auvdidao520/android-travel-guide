package com.example.travelguide.itinerary;

/**
 * In-process mailbox for a history import/export outcome (issue
 * #424). The document write runs on a background thread after the
 * system picker has closed; rotation meanwhile destroys the page
 * that started it, and delivering the result only to that instance
 * silently dropped the "target file may be incomplete" warning
 * while the half-written file stayed behind.
 *
 * <p>The mailbox outlives the page instance: {@link #publish} hands
 * the outcome to the currently resumed page, or holds it for the
 * next page to {@link #attach}. Delivery happens exactly once, the
 * write itself is never repeated, and no user file is touched.
 * Pure Java so the ownership rules are host-testable.
 */
final class HistoryTransferMailbox {
    interface Listener {
        void onOutcome(String status, boolean reload);
    }

    private Listener listener;
    private String heldStatus;
    private boolean heldReload;
    private boolean inFlight;

    /** A document read/write started; the restored page must not start another. */
    synchronized void begin() {
        inFlight = true;
    }

    synchronized boolean inFlight() {
        return inFlight;
    }

    /** The history page is resumed: deliver any held outcome to it, once. */
    void attach(Listener next) {
        String status;
        boolean reload;
        synchronized (this) {
            listener = next;
            status = heldStatus;
            reload = heldReload;
            heldStatus = null;
            heldReload = false;
        }
        if (status != null && next != null) next.onOutcome(status, reload);
    }

    /** The page left the front (paused or destroyed): stop delivering to it. */
    synchronized void detach(Listener leaving) {
        if (listener == leaving) listener = null;
    }

    /** The transfer settled: deliver now, or hold for the restored page. */
    void publish(String status, boolean reload) {
        Listener target;
        synchronized (this) {
            inFlight = false;
            target = listener;
            if (target == null) {
                heldStatus = status;
                heldReload = reload;
            }
        }
        if (target != null) target.onOutcome(status, reload);
    }
}
