package com.example.travelguide.places;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * In-process mailbox for an accepted 「保存标记点」 save from a place
 * detail (issue #497). The write queues on a background thread;
 * closing the detail or rotating meanwhile does not cancel it, but
 * delivering the result only into that dialog silently dropped a
 * storage failure -- no mark in the list and no word it had failed.
 *
 * <p>The mailbox outlives the detail and the page instance:
 * {@link #publish} hands the outcome to the currently attached
 * list page for the same account, or holds it (in order, for
 * several queued saves) for that account's next page to
 * {@link #attach}. Delivery happens exactly once and consuming
 * never re-saves; the outcome carries the place payload so a
 * failure can offer a user-confirmed retry of the same place.
 * Pure Java so the ownership rules are host-testable.
 */
final class PlaceSaveMailbox<T> {
    /** Returns true when this page took the outcome. */
    interface Listener<T> {
        boolean onOutcome(Outcome<T> outcome);
    }

    static final class Outcome<T> {
        final String account;
        final T payload;
        final String placeName;
        final boolean success;
        final boolean inserted;

        Outcome(String account, T payload, String placeName,
                boolean success, boolean inserted) {
            this.account = account;
            this.payload = payload;
            this.placeName = placeName;
            this.success = success;
            this.inserted = inserted;
        }
    }

    private Listener<T> listener;
    private final ArrayDeque<Outcome<T>> held = new ArrayDeque<>();
    private String inFlightAccount;
    private int inFlightCount;

    /** A save the user confirmed started for {@code account}. */
    synchronized void begin(String account) {
        inFlightAccount = account;
        inFlightCount++;
    }

    /** Whether that account has an accepted save still settling. */
    synchronized boolean inFlight(String account) {
        return inFlightCount > 0 && account != null
            && account.equals(inFlightAccount);
    }

    /**
     * The detail stayed open and handled the result itself: clear
     * one in-flight save, hold nothing.
     */
    synchronized void settle(String account) {
        if (inFlightCount > 0 && account != null
                && account.equals(inFlightAccount))
            inFlightCount--;
    }

    /** A page is showing: deliver held outcomes it accepts, once. */
    void attach(Listener<T> next) {
        List<Outcome<T>> pending;
        synchronized (this) {
            listener = next;
            pending = new ArrayList<>(held);
        }
        if (next == null) return;
        for (Outcome<T> outcome : pending) {
            if (next.onOutcome(outcome)) {
                synchronized (this) {
                    held.remove(outcome);
                }
            }
        }
    }

    /**
     * A page left the front: stop delivering to it. Only the
     * leaving listener detaches, so a successor that already
     * attached keeps receiving.
     */
    synchronized void detach(Listener<T> leaving) {
        if (listener == leaving) listener = null;
    }

    /** The save settled: deliver now, or hold for the list page. */
    void publish(Outcome<T> outcome) {
        Listener<T> target;
        synchronized (this) {
            if (inFlightCount > 0
                    && outcome.account.equals(inFlightAccount))
                inFlightCount--;
            target = listener;
        }
        if (target == null || !target.onOutcome(outcome)) {
            synchronized (this) {
                held.addLast(outcome);
            }
        }
    }
}
