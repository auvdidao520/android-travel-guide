package com.example.travelguide.places;

/**
 * Regression for issue #343: tapping 「回到我的位置」 and rotating while
 * the fix was still in flight silently cancelled the request -- pause
 * cancelled the locator, the pending flag had already been consumed
 * when the request started, and saved state held nothing, so the
 * recreated map neither continued nor said anything. An interrupted
 * request must become pending again and ride in saved state so the
 * recreated panel resumes the same one fix; a finished request must
 * not restart, and no coordinate is ever stored.
 */
public final class PendingLocateHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Tapped before the map is ready: pending, not yet started.
        PendingLocate tapped = new PendingLocate();
        check(!tapped.savedPending(), "no tap means nothing pending");
        tapped.request();
        check(tapped.savedPending(), "tap before ready is pending");
        check(!tapped.tryStart(false), "not ready means not started");
        check(tapped.savedPending(), "unstarted request stays pending");
        cases++;

        // Started, then rotation interrupts it: it must be pending
        // again in saved state, and the recreated panel starts it once.
        check(tapped.tryStart(true), "ready starts the request");
        check(!tapped.tryStart(true), "in-flight request does not start twice");
        check(tapped.savedPending(), "in-flight request is saved as pending");
        tapped.interrupted();
        check(tapped.savedPending(), "interrupted request is pending again");
        PendingLocate rotated = new PendingLocate();
        rotated.restore(tapped.savedPending());
        check(rotated.tryStart(true), "recreated panel resumes the same request");
        check(!rotated.tryStart(true), "resumed request starts only once");
        cases++;

        // Finished (found or unavailable): nothing to save or restart,
        // even across recreation.
        rotated.finished();
        check(!rotated.savedPending(), "finished request is not pending");
        PendingLocate afterFinish = new PendingLocate();
        afterFinish.restore(rotated.savedPending());
        check(!afterFinish.tryStart(true), "finished request never restarts");
        cases++;

        // Interrupting with nothing in flight invents no request.
        PendingLocate idle = new PendingLocate();
        idle.interrupted();
        check(!idle.savedPending(), "idle interrupt stays idle");
        check(!idle.tryStart(true), "idle panel starts nothing");
        cases++;

        // A fresh tap after finishing starts a new request normally.
        rotated.request();
        check(rotated.tryStart(true), "new tap after finish starts again");
        cases++;

        System.out.println("PendingLocateHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
