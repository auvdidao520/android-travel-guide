package com.example.travelguide.notes;

/**
 * Regression for issue #453: exporting a note and rotating while the
 * chosen file was still being written swallowed the result -- the
 * failure notice only went to the destroyed editor instance, so the
 * user could take an incomplete file for a complete note. The single
 * write's outcome must be retained and delivered exactly once to
 * whichever instance is alive, and the write must never be re-run.
 */
public final class PendingExportWriteHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Rotation mid-write: old instance detaches, the write fails,
        // recreated instance attaches and is woken at once.
        PendingExportWrite pending = new PendingExportWrite();
        int[] wakes = {0};
        Runnable first = () -> wakes[0]++;
        Runnable second = () -> wakes[0] += 10;
        pending.attach(first);
        pending.detach(first);
        pending.complete(false);
        check(wakes[0] == 0, "destroyed instance is not woken");
        check(pending.outcome() == Boolean.FALSE,
            "write failure is retained across recreation");
        pending.attach(second);
        check(wakes[0] == 10, "recreated instance is woken for the retained outcome");
        check(pending.tryConsume(), "first claimant delivers the outcome");
        check(!pending.tryConsume(), "outcome is delivered exactly once");
        check(pending.isConsumed(), "consumed outcome stays consumed");
        cases++;

        // No rotation: the starting instance receives its own outcome.
        PendingExportWrite direct = new PendingExportWrite();
        int[] directWakes = {0};
        direct.attach(() -> directWakes[0]++);
        direct.complete(true);
        check(directWakes[0] == 1, "live instance is woken when the write lands");
        check(direct.tryConsume(), "live instance claims the success");
        cases++;

        // The first outcome wins: one write cannot report both ways.
        PendingExportWrite once = new PendingExportWrite();
        once.complete(false);
        once.complete(true);
        check(once.outcome() == Boolean.FALSE, "first outcome is final");
        cases++;

        // Still writing: nothing to deliver yet.
        PendingExportWrite running = new PendingExportWrite();
        check(running.outcome() == null, "running write has no outcome");
        check(!running.tryConsume(), "running write cannot be consumed");
        cases++;

        System.out.println("PendingExportWriteHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
