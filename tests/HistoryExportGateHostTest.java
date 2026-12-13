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
        front.prepared();
        equal(true, front.consumeIfReady(false));
        equal(false, front.held());
        cases++;

        // Prepared after leaving for another trip (paused, not
        // destroyed): hold, do not launch over the new page. Returning
        // to history releases the held handoff exactly once.
        HistoryExportGate left = new HistoryExportGate();
        left.resumed();
        left.paused();
        left.prepared();
        equal(false, left.consumeIfReady(false));
        left.resumed();
        equal(true, left.consumeIfReady(false));
        cases++;

        // A failure that lands while away is held the same way, so its
        // toast cannot cover the other trip either.
        HistoryExportGate failed = new HistoryExportGate();
        failed.resumed();
        failed.paused();
        failed.prepared();
        equal(false, failed.consumeIfReady(false));
        failed.resumed();
        equal(true, failed.consumeIfReady(false));
        cases++;

        // Prepared before the page was ever resumed (still starting):
        // hold until the first resume.
        HistoryExportGate starting = new HistoryExportGate();
        starting.prepared();
        equal(false, starting.consumeIfReady(false));
        starting.resumed();
        equal(true, starting.consumeIfReady(false));
        cases++;

        // Nothing held: resuming releases nothing.
        HistoryExportGate idle = new HistoryExportGate();
        idle.resumed();
        equal(false, idle.consumeIfReady(false));
        cases++;

        // #804: B is writing while A returns with a prepared export.
        // Settling in the foreground needs no second resume; settling
        // away must wait. Preparation may also finish after A returned.
        for (boolean prepareFirst : new boolean[]{true, false}) {
            for (boolean away : new boolean[]{true, false}) {
                HistoryExportGate a = new HistoryExportGate();
                if (prepareFirst) a.prepared();
                a.resumed();
                if (!prepareFirst) a.prepared();
                equal(false, a.consumeIfReady(true));
                a.paused();
                a.resumed();
                equal(false, a.consumeIfReady(true));
                equal(true, a.held());
                if (away) {
                    a.paused();
                    equal(false, a.consumeIfReady(false));
                    a.resumed();
                }
                equal(true, a.consumeIfReady(false));
                equal(false, a.held());
                equal(false, a.consumeIfReady(false));
                cases++;
            }
        }

        System.out.println("HistoryExportGateHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
