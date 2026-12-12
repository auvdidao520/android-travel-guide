package com.example.travelguide.places;

/**
 * Regression for issue #475: on a single-place map, tapping 「AI 行程」
 * starts a saved-places read to supplement the picker. Rotating while
 * that read was still running destroyed the old page, whose callback
 * then dropped the result: the recreated page showed no picker and no
 * restoring hint, and the tap had to be repeated. The unfinished
 * supplement request must ride in saved state so the recreated page
 * opens the picker once (or reports the read failure); a finished
 * request must never reopen, and nothing auto-submits a plan.
 */
public final class PendingPlannerOpenHostTest {
    private static int cases;

    public static void main(String[] args) {
        // No tap: nothing to save or resume.
        PendingPlannerOpen idle = new PendingPlannerOpen();
        check(!idle.savedPending(), "no tap means nothing pending");
        check(!idle.tryStart(), "idle page starts no supplement read");
        cases++;

        // Tap starts the read; rotation mid-read keeps it pending in
        // saved state, and the recreated page resumes it exactly once.
        PendingPlannerOpen tapped = new PendingPlannerOpen();
        tapped.request();
        check(tapped.savedPending(), "tap is pending before the read starts");
        check(tapped.tryStart(), "tap starts the supplement read");
        check(!tapped.tryStart(), "in-flight read does not start twice");
        check(tapped.savedPending(), "in-flight read is saved as pending");
        PendingPlannerOpen rotated = new PendingPlannerOpen();
        rotated.restore(tapped.savedPending());
        check(rotated.savedPending(), "recreated page still owes the picker");
        check(rotated.tryStart(), "recreated page resumes the supplement read");
        check(!rotated.tryStart(), "resumed read starts only once");
        check(rotated.savedPending(), "resumed read survives another rotation");
        cases++;

        // Read finished (picker shown or failure reported): nothing
        // left to save, and recreation must not reopen the picker.
        rotated.finished();
        check(!rotated.savedPending(), "finished request is not pending");
        PendingPlannerOpen afterFinish = new PendingPlannerOpen();
        afterFinish.restore(rotated.savedPending());
        check(!afterFinish.tryStart(), "finished request never reopens");
        cases++;

        // A fresh tap after finishing starts a new request normally.
        rotated.request();
        check(rotated.tryStart(), "new tap after finish starts again");
        rotated.finished();
        check(!rotated.savedPending(), "second finish clears the request");
        cases++;

        System.out.println("PendingPlannerOpenHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
