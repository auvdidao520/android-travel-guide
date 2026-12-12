package com.example.travelguide.itinerary;

/**
 * How one 分天安排 read ended. Pure Java so the distinction can be
 * host-tested without Android.
 *
 * <p>A thrown read is a transient failure: the record may be fine
 * and the same itinerary must be retryable in-page. A completed
 * read that found no plannable layout is genuinely unplannable --
 * retrying cannot fix it. Conflating the two stranded the user on
 * 「这条记录目前无法分天」 after one temporary database error, with
 * no way back except leaving and reopening the record (#476).
 */
final class ItineraryDaysLoad {
    enum Outcome {
        LOADED(false),
        TRANSIENT_FAILURE(true),
        UNPLANNABLE(false);

        private final boolean retryable;

        Outcome(boolean retryable) { this.retryable = retryable; }

        /** Whether the page offers retrying the same itinerary. */
        boolean retryable() { return retryable; }
    }

    private ItineraryDaysLoad() { }

    /**
     * Classify one read: {@code threw} when the store raised,
     * {@code found} when it returned a plannable state. A throw
     * wins over any stale state: the read did not complete.
     */
    static Outcome classify(boolean threw, boolean found) {
        if (threw) return Outcome.TRANSIENT_FAILURE;
        return found ? Outcome.LOADED : Outcome.UNPLANNABLE;
    }
}
