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

        /**
         * The transfer owning {@code token} settled, whether or
         * not its outcome travels through this mailbox: a page
         * that adopted that transfer's occupation (#606) must
         * release its copy even when the outcome itself is
         * delivered elsewhere, as an import's is (#635).
         */
        default void onSettled(long token) { }
    }

    private Listener listener;
    private String heldStatus;
    private boolean heldReload;
    private boolean inFlight;
    private long nextTransfer;
    private long activeTransfer;

    /**
     * A document read/write started; the restored page must not
     * start another. Returns the token that owns the shared busy
     * flag: only settling that token releases it, so a transfer
     * that finishes late cannot clear a newer transfer's flag.
     */
    synchronized long begin() {
        inFlight = true;
        activeTransfer = ++nextTransfer;
        return activeTransfer;
    }

    /**
     * The transfer settled and its outcome travels elsewhere
     * (a history import reports through HistoryPendingImport):
     * release that token's shared busy flag without publishing a
     * second outcome here. Without this, a finished import left
     * the flag set forever and a reopened history page could
     * neither import nor export again (issue #616).
     */
    void settle(long token) {
        Listener target;
        synchronized (this) {
            if (token == activeTransfer) inFlight = false;
            target = listener;
        }
        // Tell the resumed page that adopted this occupation so
        // it can release its copy (#635); the outcome itself
        // still travels only through HistoryPendingImport.
        if (target != null) target.onSettled(token);
    }

    synchronized boolean inFlight() {
        return inFlight;
    }

    /** Token owning the shared busy flag, or 0 when none is in flight. */
    synchronized long activeToken() {
        return inFlight ? activeTransfer : 0;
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

    /**
     * The transfer settled: deliver now, or hold for the restored
     * page. Only the owning token releases the busy flag; a stale
     * outcome is still delivered exactly once.
     */
    void publish(long token, String status, boolean reload) {
        Listener target;
        boolean settled;
        synchronized (this) {
            settled = token == activeTransfer;
            if (settled) inFlight = false;
            target = listener;
            if (target == null) {
                heldStatus = status;
                heldReload = reload;
            }
        }
        if (target != null) {
            target.onOutcome(status, reload);
            // Same adopted-occupation release as settle (#635):
            // the outcome toast above does not by itself prove
            // the occupation this page copied is the one that
            // just finished.
            if (settled) target.onSettled(token);
        }
    }
}
