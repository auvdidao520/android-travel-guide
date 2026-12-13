package com.example.travelguide.itinerary;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * One process-local plan-trip ticket, retained across Activity recreation
 * (rotation) in the same process so the recreated page keeps polling the
 * original receipt instead of dropping it and asking for a new plan (#125).
 * The receipt capability is minted here, before submission, and lives only
 * in this object -- never in the saved-state Bundle, the UI, or logs -- so
 * process death still ends the ticket, exactly like {@link AsyncMapDraft}.
 * Only the status GET is ever retried, never a new submission.
 */
final class AsyncPlanTrip {
    final String goal;
    private final ItineraryRoute selected;
    private final String authorization;
    private final long deadline = System.nanoTime() + PlanTripClient.TIMEOUT_MS * 1_000_000L;
    private boolean started;
    // Earliest next status query on this receipt: the acceptance's
    // Retry-After before the first GET (#662), then each waiting
    // reply's Retry-After (#456) or the default pause. Shared on
    // the ticket, not kept in one await() call, so a page recreated
    // during any of those waits only waits out the remainder
    // instead of querying early (#703); 0 when no wait applies
    // (resumed or uncertain submission, asked at once as before).
    // An elapsed window is never reused: only a positive remainder
    // is waited out.
    private volatile long nextPollNotBeforeNanos;
    private IOException submitFailure;
    private volatile String stage;
    // The page currently showing this receipt (#835): a stage
    // advance brought back by the destroyed page's in-flight GET
    // must reach the recreated page, not only that GET's callback.
    private Consumer<String> stageListener;
    // Retry-After limits the next GET, not delivery of an already settled
    // receipt. Wake every waiting owner on that one terminal result (#811).
    private final CountDownLatch terminalReady = new CountDownLatch(1);
    private volatile PlanTripClient.Draft completed;
    private volatile OvsaClient.Failure terminalFailure;

    AsyncPlanTrip(ItineraryRoute selected, String goal) {
        this.selected = selected;
        this.goal = goal;
        authorization = "Bearer " + PlanTripClient.newCapability();
    }

    /** Last native-task stage the receipt reported, for the recreated page. */
    String stage() { return stage; }

    /**
     * Observe stage advances as the page now showing this receipt
     * (#835), replacing any destroyed predecessor. The current
     * stage is replayed at once so an advance landing between
     * registering and the page's snapshot cannot fall between
     * them; the page dedupes and never moves backwards.
     */
    synchronized void observeStage(Consumer<String> listener) {
        stageListener = listener;
        if (listener != null && stage != null) listener.accept(stage);
    }

    /** Unregister only if {@code listener} is still the observer. */
    synchronized void clearStageListener(Consumer<String> listener) {
        if (stageListener == listener) stageListener = null;
    }

    /**
     * Submit once (serialized across recreation), then poll the original
     * receipt until the draft arrives, a terminal failure surfaces, or the
     * owner stops being {@code active} -- in which case null is returned
     * undelivered and a recreated owner may resume this same request.
     */
    PlanTripClient.Draft await(PlanTripClient client, BooleanSupplier active,
            Consumer<String> progress) throws IOException, InterruptedException {
        PlanTripClient.Draft settled = settledDraft();
        if (settled != null) return settled;
        if (!active.getAsBoolean()) return null;
        startOnce(client, active, progress);
        if (!active.getAsBoolean()) return null;
        // A confirmed submission waits before its first GET: the
        // acceptance's Retry-After when it advertised one (#662),
        // else one default poll interval, as before. The same
        // shared window paces a recreated owner resuming during a
        // later reply's wait (#703). A resumed receipt whose wait
        // already elapsed is checked at once so the recreated page
        // does not sit on a stale waiting label, and so is a
        // submission whose POST outcome was uncertain (#124): the
        // original receipt is asked directly, never resent.
        // pause() still caps the wait by the deadline.
        PlanTripClient.Draft waited = waitForNextPollWindow();
        if (waited != null) return waited;
        while (active.getAsBoolean()) {
            if (Thread.interrupted()) throw new InterruptedException();
            // The other owner may have recorded a later window
            // while this one was between polls (#703).
            PlanTripClient.Draft windowed = waitForNextPollWindow();
            if (windowed != null) return windowed;
            if (!active.getAsBoolean()) return null;
            PlanTripClient.Draft draft;
            int waitMs = 2_000;
            try {
                PlanTripClient.Poll poll = client.poll(selected, authorization, deadline,
                    stage -> reportStage(stage, progress));
                draft = poll.draft();
                // A still-processing 202's Retry-After paces the next
                // poll of the same receipt (#456), like a bare gateway
                // transient below; pause() still caps by the deadline
                // and the hint itself is capped when read (#364).
                if (draft == null && poll.retryAfterMs() > 0) waitMs = poll.retryAfterMs();
            } catch (OvsaClient.Failure terminal) {
                // A received HTTP status with an explicit outcome
                // (cancelled, failed, invalid reply) is the receipt's
                // real outcome: never retry it, and keep it so a
                // recreated owner sees the same outcome. But one
                // receipt has one terminal outcome (#615): if the
                // destroyed owner's in-flight GET already landed a
                // complete valid draft, this later corrupt reply
                // must not overwrite it -- the recreated page gets
                // that draft instead of a damaged-reply error.
                return recordTerminal(terminal);
            } catch (PlanTripClient.GatewayTransient gateway) {
                // A bare gateway 502/503/504 with no terminal error body,
                // or a 429 rate-limiting this status query (#494), is
                // not the accepted ticket's outcome (#151). Keep
                // polling the same receipt -- never resubmit -- honouring
                // Retry-After when the gateway advertised one, until the
                // whole-request deadline.
                if (System.nanoTime() >= deadline) return recordTimeout();
                if (gateway.retryAfterMs > 0) waitMs = gateway.retryAfterMs;
                draft = null;
            } catch (IOException transientFault) {
                // No status was received (one poll stalled past its read
                // timeout, connection reset, ...). The accepted ticket may
                // still finish, so keep polling the same receipt until the
                // whole-request deadline (#112).
                if (System.nanoTime() >= deadline) return recordTimeout();
                draft = null;
            }
            if (draft != null) return recordCompleted(draft);
            // Record this reply's wait on the shared ticket before
            // pausing, so a page recreated during the pause waits
            // only the remainder (#703) -- even if this owner is
            // already gone by the time the pause would start.
            recordNextPollWait(waitMs);
            // The other owner's poll may have settled this receipt
            // while this one was still waiting: serve that one
            // terminal outcome instead of polling again.
            PlanTripClient.Draft settledNow = settledDraft();
            if (settledNow != null) return settledNow;
            if (!active.getAsBoolean()) return null;
            PlanTripClient.Draft done = pause(waitMs);
            if (done != null) return done;
        }
        return null;
    }

    // A recreated Activity may arrive while the response to POST is still in
    // flight. Serialize the decision and let it use the same receipt after
    // that call finishes; the POST itself is sent exactly once. A
    // submission the server confirmed here records when the first
    // GET may go out (its Retry-After, else the default pause,
    // #662); an uncertain POST outcome (#124) records only the
    // gateway's own advertised wait when it sent one (#841) and is
    // otherwise polled at once, and only a definite failure
    // (explicit rejection, spent budget) is cached for a recreated
    // owner.
    private synchronized void startOnce(PlanTripClient client, BooleanSupplier active,
            Consumer<String> progress) throws IOException {
        if (started) {
            if (submitFailure != null) throw submitFailure;
            return;
        }
        if (!active.getAsBoolean()) return;
        started = true;
        try {
            PlanTripClient.Submission submission = client.submit(
                selected, goal, authorization, deadline,
                stage -> reportStage(stage, progress));
            if (submission.draft() != null) {
                // A same-receipt replay completed on POST (#788). Retain it
                // even when this owner is destroyed before the reply arrives.
                recordCompleted(submission.draft());
            } else if (submission.confirmed()) {
                int waitMs = submission.retryAfterMs() > 0
                    ? submission.retryAfterMs() : 2_000;
                recordNextPollWait(waitMs);
            } else if (submission.retryAfterMs() > 0) {
                // Uncertain outcome, but the gateway advertised a
                // wait on its bare 503 (#841): honour it before the
                // first receipt GET instead of asking at once. With
                // no usable hint the receipt is still asked directly
                // (#124), and the POST is never resent either way.
                recordNextPollWait(submission.retryAfterMs());
            }
        } catch (IOException failure) {
            submitFailure = failure;
            throw failure;
        }
    }

    // Stage reports only ever advance (#175). After rotation the recreated
    // page can see "started" while the destroyed page's earlier GET is
    // still in flight; when that stale reply finally reports "created" it
    // must neither move the shared stage backwards nor reach the page as
    // progress. Serialized so concurrent submit/poll callbacks compare and
    // forward in one order; reentrant under startOnce's monitor.
    private synchronized void reportStage(String next, Consumer<String> progress) {
        if (stageRank(next) < stageRank(stage)) return;
        stage = next;
        // Notify the page showing the receipt now (#835): the GET
        // that brought this advance may belong to the destroyed
        // predecessor, whose callback the recreated page never
        // sees. With no observer, the querying owner is told.
        if (stageListener != null) stageListener.accept(next);
        else progress.accept(next);
    }

    // The native-task stage vocabulary is "t<id> created|started"
    // (PlanTripClient). Anything unrecognized ranks below both, so it can
    // be a first report but never overwrites a known stage.
    private static int stageRank(String value) {
        if (value == null) return -1;
        if (value.endsWith(" started")) return 1;
        if (value.endsWith(" created")) return 0;
        return -1;
    }

    // Terminal arbitration (#615): exactly one of a validated draft
    // or a terminal failure settles this receipt, whichever is
    // recorded first under this monitor. A later outcome of the
    // other kind -- a corrupt reply after a valid draft, a draft
    // after a delivered failure, a timeout racing either -- serves
    // the settled outcome instead of replacing it, so the destroyed
    // and recreated owners can never report different results for
    // the same receipt. No recovery POST is ever sent.
    private synchronized PlanTripClient.Draft settledDraft()
            throws OvsaClient.Failure {
        if (completed != null) return completed;
        if (terminalFailure != null) throw terminalFailure;
        return null;
    }

    private synchronized PlanTripClient.Draft recordCompleted(
            PlanTripClient.Draft draft) throws OvsaClient.Failure {
        if (completed == null && terminalFailure == null) {
            completed = draft;
            terminalReady.countDown();
        }
        return settledDraft();
    }

    private synchronized PlanTripClient.Draft recordTerminal(
            OvsaClient.Failure terminal) throws OvsaClient.Failure {
        if (completed == null && terminalFailure == null) {
            terminalFailure = terminal;
            terminalReady.countDown();
        }
        return settledDraft();
    }

    private PlanTripClient.Draft recordTimeout() throws OvsaClient.Failure {
        return recordTerminal(
            new OvsaClient.Failure(OvsaClient.Problem.TIMED_OUT, 0));
    }

    // The latest advertised wait wins, but a shorter concurrent
    // hint never shortens a window already promised to the server.
    private synchronized void recordNextPollWait(int waitMs) {
        long until = System.nanoTime() + waitMs * 1_000_000L;
        if (until > nextPollNotBeforeNanos) nextPollNotBeforeNanos = until;
    }

    // Wait out only the still-valid remainder of the shared window
    // (#703); an elapsed hint is not reused. Returns the settled
    // draft if the other owner landed it meanwhile.
    private PlanTripClient.Draft waitForNextPollWindow()
            throws InterruptedException, OvsaClient.Failure {
        long remainingNanos = nextPollNotBeforeNanos - System.nanoTime();
        if (remainingNanos <= 0) return settledDraft();
        return pause((int) Math.min(Integer.MAX_VALUE,
            (remainingNanos + 999_999L) / 1_000_000L));
    }

    private PlanTripClient.Draft pause(int millis)
            throws InterruptedException, OvsaClient.Failure {
        try {
            terminalReady.await(Math.min(millis, OvsaClient.remaining(deadline)),
                TimeUnit.MILLISECONDS);
        } catch (SocketTimeoutException expired) {
            return recordTimeout();
        }
        // The other owner's GET may have landed the draft while
        // this owner waited between polls.
        return settledDraft();
    }
}
