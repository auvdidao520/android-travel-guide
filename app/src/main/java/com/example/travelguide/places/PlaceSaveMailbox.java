package com.example.travelguide.places;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
 * In-flight saves are also tracked per place (#696), so a detail
 * restored by rotation for a place still being saved can show
 * saving instead of offering a second write, while other places
 * stay saveable. Pure Java so the ownership rules are
 * host-testable.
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
        /** Place identity, so an open detail for the same place
         *  can recognise its own save's outcome (#696). */
        final String placeId;

        Outcome(String account, T payload, String placeName,
                boolean success, boolean inserted) {
            this(account, payload, placeName, success, inserted, null);
        }

        Outcome(String account, T payload, String placeName,
                boolean success, boolean inserted, String placeId) {
            this.account = account;
            this.payload = payload;
            this.placeName = placeName;
            this.success = success;
            this.inserted = inserted;
            this.placeId = placeId;
        }
    }

    private Listener<T> listener;
    private final ArrayDeque<Outcome<T>> held = new ArrayDeque<>();
    private String inFlightAccount;
    private int inFlightCount;
    /** In-flight saves by account + place (#696). */
    private final Map<String, Integer> inFlightPlaces = new HashMap<>();

    private static String placeKey(String account, String placeId) {
        return account + "\0" + placeId;
    }

    /** A save the user confirmed started for {@code account}. */
    synchronized void begin(String account) {
        begin(account, null);
    }

    /** A save of one place started (#696). */
    synchronized void begin(String account, String placeId) {
        inFlightAccount = account;
        inFlightCount++;
        if (account != null && placeId != null)
            inFlightPlaces.merge(placeKey(account, placeId), 1, Integer::sum);
    }

    /** Whether that account has an accepted save still settling. */
    synchronized boolean inFlight(String account) {
        return inFlightCount > 0 && account != null
            && account.equals(inFlightAccount);
    }

    /**
     * Whether this place's accepted save is still settling for
     * {@code account} (#696): its restored detail shows saving
     * and must not offer a second write; other places are free.
     */
    synchronized boolean inFlight(String account, String placeId) {
        return account != null && placeId != null
            && inFlightPlaces.getOrDefault(placeKey(account, placeId), 0) > 0;
    }

    /**
     * The detail stayed open and handled the result itself: clear
     * one in-flight save, hold nothing.
     */
    synchronized void settle(String account) {
        settle(account, null);
    }

    /** The detail handled this place's result itself (#696). */
    synchronized void settle(String account, String placeId) {
        if (inFlightCount > 0 && account != null
                && account.equals(inFlightAccount))
            inFlightCount--;
        clearPlace(account, placeId);
    }

    private void clearPlace(String account, String placeId) {
        if (account == null || placeId == null) return;
        String key = placeKey(account, placeId);
        int left = inFlightPlaces.getOrDefault(key, 0) - 1;
        if (left > 0) inFlightPlaces.put(key, left);
        else inFlightPlaces.remove(key);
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
            clearPlace(outcome.account, outcome.placeId);
            target = listener;
        }
        if (target == null || !target.onOutcome(outcome)) {
            synchronized (this) {
                held.addLast(outcome);
            }
        }
    }
}
