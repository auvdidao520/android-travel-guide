package com.example.travelguide.itinerary;

/**
 * Regression for issue #450: importing a history trip and rotating
 * while the file was still being read swallowed the result -- the
 * outcome was only delivered to the destroyed instance, so a read
 * failure showed nothing on the recreated page. The single run's
 * outcome must be retained and delivered exactly once to whichever
 * instance is alive, and the import must never be re-run (a success
 * would duplicate the trip).
 */
public final class HistoryPendingImportHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Rotation mid-import: old instance detaches, outcome lands,
        // recreated instance attaches and is woken at once.
        HistoryPendingImport pending = new HistoryPendingImport();
        int[] wakes = {0};
        Runnable first = () -> wakes[0]++;
        Runnable second = () -> wakes[0] += 10;
        pending.attach(first);
        pending.detach(first);
        pending.complete(HistoryPendingImport.Outcome.FAILED);
        check(wakes[0] == 0, "destroyed instance is not woken");
        check(pending.outcome() == HistoryPendingImport.Outcome.FAILED,
            "failure outcome is retained across recreation");
        pending.attach(second);
        check(wakes[0] == 10, "recreated instance is woken for the retained outcome");
        check(pending.tryConsume(), "first claimant delivers the outcome");
        check(!pending.tryConsume(), "outcome is delivered exactly once");
        check(pending.isConsumed(), "consumed outcome stays consumed");
        cases++;

        // No rotation: the starting instance receives its own outcome.
        HistoryPendingImport direct = new HistoryPendingImport();
        int[] directWakes = {0};
        direct.attach(() -> directWakes[0]++);
        direct.complete(HistoryPendingImport.Outcome.SUCCESS);
        check(directWakes[0] == 1, "live instance is woken when the outcome lands");
        check(direct.tryConsume(), "live instance claims the success");
        cases++;

        // The first outcome wins: a late completion never overwrites
        // it, so one import cannot report both success and failure.
        HistoryPendingImport once = new HistoryPendingImport();
        once.complete(HistoryPendingImport.Outcome.SUCCESS);
        once.complete(HistoryPendingImport.Outcome.FAILED);
        check(once.outcome() == HistoryPendingImport.Outcome.SUCCESS,
            "first outcome is final");
        cases++;

        // Still running: nothing to deliver yet.
        HistoryPendingImport running = new HistoryPendingImport();
        check(running.outcome() == null, "running import has no outcome");
        check(!running.tryConsume(), "running import cannot be consumed");
        cases++;

        // #781: after B takes the subscription, returning A needs
        // either an explicit release or a live listener, never silence.
        for (HistoryPendingImport.Outcome result : HistoryPendingImport.Outcome.values()) {
            HistoryPendingImport taken = new HistoryPendingImport();
            int[] deliveries = {0};
            Runnable a = () -> deliveries[0]++;
            Runnable b = () -> {
                check(taken.tryConsume(), "B claims the outcome");
                deliveries[0]++;
            };
            check(taken.attach(a) && taken.attach(b), "B takes over a live import");
            taken.complete(result);
            check(!taken.attach(a), "returning A releases its wait after B consumed");
            check(deliveries[0] == 1, "returning A does not repeat B's notice");
            cases++;

            for (boolean settled : new boolean[]{false, true}) {
                HistoryPendingImport back = new HistoryPendingImport();
                deliveries[0] = 0;
                back.attach(a);
                back.attach(b);
                back.detach(b);
                if (settled) back.complete(result);
                check(back.attach(a), "A reclaims import when B left");
                if (!settled) back.complete(result);
                check(deliveries[0] == 1 && back.outcome() == result && back.tryConsume(),
                    "A receives the original result before or after resuming");
                check(!back.attach(a) && deliveries[0] == 1, "delivered exactly once");
                cases++;
            }
        }

        System.out.println("HistoryPendingImportHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
