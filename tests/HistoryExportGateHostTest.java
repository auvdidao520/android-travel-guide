package com.example.travelguide.itinerary;

/**
 * Regression for issue #242: an export prepared on the history page
 * launched the system document picker as soon as preparation finished,
 * even after the user had opened another trip's map/days page and the
 * history page was only paused. The picker (and a failure notice) must
 * wait until the history page is resumed again; a finished/destroyed
 * page drops the handoff entirely.
 */
public final class HistoryExportGateHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Prepared while the history page is in front: launch at once.
        HistoryExportGate front = new HistoryExportGate();
        front.resumed();
        equal(HistoryExportGate.Decision.LAUNCH, front.prepared());
        cases++;

        // Prepared after leaving for another trip (paused, not
        // destroyed): hold, do not launch over the new page. Returning
        // to history releases the held handoff exactly once.
        HistoryExportGate left = new HistoryExportGate();
        left.resumed();
        left.paused();
        equal(HistoryExportGate.Decision.HOLD, left.prepared());
        equal(false, left.consumeHeldOnResume());
        left.resumed();
        equal(true, left.consumeHeldOnResume());
        equal(false, left.consumeHeldOnResume());
        cases++;

        // A failure that lands while away is held the same way, so its
        // toast cannot cover the other trip either.
        HistoryExportGate failed = new HistoryExportGate();
        failed.resumed();
        failed.paused();
        equal(HistoryExportGate.Decision.HOLD, failed.prepared());
        failed.resumed();
        equal(true, failed.consumeHeldOnResume());
        cases++;

        // Prepared before the page was ever resumed (still starting):
        // hold until the first resume.
        HistoryExportGate starting = new HistoryExportGate();
        equal(HistoryExportGate.Decision.HOLD, starting.prepared());
        starting.resumed();
        equal(true, starting.consumeHeldOnResume());
        cases++;

        // Nothing held: resuming releases nothing.
        HistoryExportGate idle = new HistoryExportGate();
        idle.resumed();
        equal(false, idle.consumeHeldOnResume());
        cases++;

        System.out.println("HistoryExportGateHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
