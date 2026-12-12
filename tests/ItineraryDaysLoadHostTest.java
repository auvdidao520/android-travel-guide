package com.example.travelguide.itinerary;

/**
 * Regression for issue #476: opening a saved multi-day itinerary hit
 * one transient database read error and landed on 「这条记录目前无法分天」
 * with no in-page retry -- the same message as a record that truly
 * cannot be split into days. Even after the database recovered, the
 * page stayed on the failure until the user left and reopened the
 * record. A thrown read must be classified as a retryable transient
 * failure, distinct from a record that loads as genuinely
 * unplannable, so the page can offer retrying the same itinerary.
 */
public final class ItineraryDaysLoadHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Transient read error: retryable, not "cannot split".
        check(ItineraryDaysLoad.classify(true, false)
                == ItineraryDaysLoad.Outcome.TRANSIENT_FAILURE,
            "thrown read is a transient failure");
        check(ItineraryDaysLoad.Outcome.TRANSIENT_FAILURE.retryable(),
            "transient failure offers in-page retry");
        cases++;

        // Record read fine but has no plannable layout: genuinely
        // unplannable, retrying the same read cannot fix it.
        check(ItineraryDaysLoad.classify(false, false)
                == ItineraryDaysLoad.Outcome.UNPLANNABLE,
            "missing layout is unplannable, not transient");
        check(!ItineraryDaysLoad.Outcome.UNPLANNABLE.retryable(),
            "unplannable record offers no retry");
        cases++;

        // Successful read renders the saved arrangement; no retry.
        check(ItineraryDaysLoad.classify(false, true)
                == ItineraryDaysLoad.Outcome.LOADED,
            "found state loads");
        check(!ItineraryDaysLoad.Outcome.LOADED.retryable(),
            "loaded arrangement offers no retry");
        cases++;

        // A throw wins even if a stale state object exists: the read
        // did not complete, so its result must not be trusted.
        check(ItineraryDaysLoad.classify(true, true)
                == ItineraryDaysLoad.Outcome.TRANSIENT_FAILURE,
            "thrown read is never treated as loaded");
        cases++;

        System.out.println("ItineraryDaysLoadHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
