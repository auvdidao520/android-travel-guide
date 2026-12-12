package com.example.travelguide.notes;

/**
 * A note-file import whose background read/parse/save may outlive the
 * {@link TravelNotesActivity} instance that started it. Pure Java so
 * the delivery rules can be host-tested without Android, mirroring
 * {@link PendingNoteDelete}.
 *
 * <p>Unlike the pending save/delete, the import itself is never
 * re-run by a recreated instance: the first run may already have
 * saved the note, and importing again would duplicate it. Instead
 * the single run's outcome is retained here (the activity keeps the
 * instance in a static field across recreation) and delivered
 * exactly once to whichever instance is alive when it lands, so a
 * rotation during import no longer swallows the result or the error
 * (issue #400). If the process dies first, nothing is retained and
 * the recreated page says the outcome is unconfirmed rather than
 * guessing or re-importing.
 */
final class PendingNoteImport {
    enum Outcome { SUCCESS, FAILURE, SAVE_FAILURE, READ_FAILURE }

    private Outcome outcome;
    private boolean consumed;
    private Runnable wakeup;

    /** Wake {@code listener} when the outcome lands (or at once, if it already has). */
    void attach(Runnable listener) {
        Runnable wake;
        synchronized (this) {
            wakeup = listener;
            wake = outcome != null && !consumed ? listener : null;
        }
        if (wake != null) wake.run();
    }

    /** The destroyed instance stops receiving wakeups; the outcome stays retained. */
    void detach(Runnable listener) {
        synchronized (this) {
            if (wakeup == listener) wakeup = null;
        }
    }

    /** Record the single run's outcome; later calls never overwrite it. */
    void complete(boolean success) {
        complete(success ? Outcome.SUCCESS : Outcome.FAILURE);
    }

    void complete(Outcome result) {
        Runnable wake;
        synchronized (this) {
            if (outcome != null) return;
            outcome = result;
            wake = consumed ? null : wakeup;
        }
        if (wake != null) wake.run();
    }

    synchronized Outcome outcome() {
        return outcome;
    }

    synchronized boolean isConsumed() {
        return consumed;
    }

    /**
     * Whether this import still bars starting another one: from the
     * moment it starts until its outcome has been delivered. The
     * gate lives on the pending import itself, not on the page's
     * busy flag -- a list 「重试」 rebuilds the header and clears
     * busy, which used to re-enable 「导入游记」 mid-import and let
     * the same file save twice with one completion toast (#478).
     * Once the outcome is consumed, importing an independent copy
     * is allowed again.
     */
    synchronized boolean blocksNewImport() {
        return !consumed;
    }

    /** Claim delivery of the outcome; only the first claimant shows it. */
    synchronized boolean tryConsume() {
        if (outcome == null || consumed) return false;
        consumed = true;
        return true;
    }
}
