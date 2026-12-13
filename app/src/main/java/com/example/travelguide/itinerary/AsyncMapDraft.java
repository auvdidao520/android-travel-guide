package com.example.travelguide.itinerary;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One process-local request. Only GET is retried, never a new submission. */
final class AsyncMapDraft {
    enum Progress { ACCEPTED, TASK_CREATED, TASK_STARTED, RECONNECTING }
    private static final long WAIT_NS = TimeUnit.MINUTES.toNanos(5) + TimeUnit.SECONDS.toNanos(15);
    final String goal;
    private final ItineraryRoute selected;
    private final String receipt;
    private final long deadline = System.nanoTime() + WAIT_NS;
    private boolean started;
    private MapDraftWire.Step initial;
    // Latest step this receipt produced and the instant its wait
    // hint (or a transient failure's backoff) expires. A recreated
    // owner resumes from here instead of re-applying the submit
    // step's already-consumed hint, which near the total deadline
    // timed out without ever polling a ready receipt (#654).
    private MapDraftWire.Step latestStep;
    private long nextPollAtNanos;
    private OvsaClient.Failure submitFailure;
    private volatile MapDraftWire.NativeTask nativeTask;

    MapDraftWire.NativeTask nativeTask() { return nativeTask; }

    AsyncMapDraft(ItineraryRoute selected, String goal) {
        this.selected = selected;
        this.goal = goal;
        byte[] token = new byte[32];
        new SecureRandom().nextBytes(token);
        receipt = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    MapDraftWire.Reply await(OvsaClient client, BooleanSupplier active, Consumer<Progress> report)
            throws OvsaClient.Failure, InterruptedException {
        if (!active.getAsBoolean()) return null;
        checkTime();
        MapDraftWire.Step step = startOnce(client, active);
        int retryMs = 2_000;
        while (active.getAsBoolean()) {
            if (step != null && step.reply != null) {
                // A reply that only arrived after the total deadline is
                // not this round's normal completion (#402).
                checkTime();
                return step.reply;
            }
            if (step != null) {
                retryMs = 2_000;
                report.accept(observe(step.nativeTask));
            }
            // Wait only what is left of the latest hint: a hint
            // already waited out before recreation expires in the
            // past, so the resumed owner polls at once (#654).
            pauseUntilNextPoll();
            if (!active.getAsBoolean()) return null;
            checkTime();
            try {
                step = client.checkDraftReceipt(selected, receipt, budgetMs());
                recordStep(step);
            } catch (OvsaClient.Failure error) {
                if (!transientNetwork(error) && !rateLimitedPoll(error))
                    throw error;
                report.accept(Progress.RECONNECTING);
                // A rate-limited status query waits the advertised
                // delay (#631); pause() still caps it at what is
                // left of the original deadline. Without a usable
                // hint the usual backoff paces the re-poll. The
                // expiry is recorded, so recreation during this
                // wait resumes with only the remainder (#654).
                scheduleWait(error.retryAfterMs > 0 ? error.retryAfterMs : retryMs);
                retryMs = Math.min(8_000, retryMs * 2);
                step = null;
            }
        }
        return null;
    }

    // An overlapping poll during recreation may arrive late, but cannot replace the task or roll back a stage.
    private synchronized Progress observe(MapDraftWire.NativeTask candidate) {
        nativeTask = MapDraftWire.NativeTask.advance(nativeTask, candidate);
        if (nativeTask == null) return Progress.ACCEPTED;
        return nativeTask.stage == MapDraftWire.Stage.CREATED ? Progress.TASK_CREATED : Progress.TASK_STARTED;
    }

    // A recreated Activity may arrive while the response to POST is still in flight.
    // Serialize the decision and let it use the same receipt after that call finishes.
    private synchronized MapDraftWire.Step startOnce(OvsaClient client, BooleanSupplier active)
            throws OvsaClient.Failure {
        if (!active.getAsBoolean()) return null;
        if (!started) {
            started = true;
            try {
                initial = client.beginDraftReceipt(selected, goal, receipt, budgetMs());
                recordStepLocked(initial);
            } catch (OvsaClient.Failure failure) {
                if (!uncertainSubmit(failure)) submitFailure = failure;
                else if (failure.status == 202 && failure.problem == OvsaClient.Problem.INVALID_REPLY
                        && failure.retryAfterMs > 0)
                    nextPollAtNanos = System.nanoTime()
                        + TimeUnit.MILLISECONDS.toNanos(failure.retryAfterMs);
            }
        }
        if (submitFailure != null) throw submitFailure;
        // Resuming owners get the latest step, never the submit
        // step again: its hint was consumed by the first owner
        // (#654). Null means the next poll is paced only by the
        // recorded backoff expiry.
        return latestStep;
    }

    /** Record a poll result and when its wait hint expires. */
    private synchronized void recordStep(MapDraftWire.Step step) {
        recordStepLocked(step);
    }

    private void recordStepLocked(MapDraftWire.Step step) {
        latestStep = step;
        if (step != null && step.reply == null)
            nextPollAtNanos = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(step.waitMs);
    }

    /** Record a transient failure's backoff expiry; no step stands. */
    private synchronized void scheduleWait(int millis) {
        latestStep = null;
        nextPollAtNanos = System.nanoTime()
            + TimeUnit.MILLISECONDS.toNanos(millis);
    }

    /** Sleep only the unexpired remainder of the recorded wait. */
    private void pauseUntilNextPoll()
            throws InterruptedException, OvsaClient.Failure {
        long pollAt;
        synchronized (this) { pollAt = nextPollAtNanos; }
        long remainingNs = pollAt - System.nanoTime();
        if (remainingNs <= 0) return;
        long remainingMs = (remainingNs + 999_999L) / 1_000_000L;
        pause((int) Math.min(remainingMs, Integer.MAX_VALUE));
    }

    /**
     * Budget for one receipt exchange: never a fresh independent
     * allowance, only what is left of the total wait, capped at the
     * usual per-exchange limit (#402). Connect, read and delivery all
     * stay inside the original deadline.
     */
    private int budgetMs() throws OvsaClient.Failure {
        return (int) Math.min(8_000, checkTime());
    }

    private void pause(int millis) throws InterruptedException, OvsaClient.Failure {
        long left = checkTime();
        Thread.sleep(Math.min(millis, left));
    }

    private long checkTime() throws OvsaClient.Failure {
        long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (left <= 0) throw OvsaClient.receiptWaitExpired();
        return left;
    }

    /**
     * Whether a failed submission POST is uncertain rather than a
     * definite rejection (#479): the gateway may have forwarded it
     * and the backend may already hold this receipt, so the caller
     * polls the original receipt within the same deadline instead
     * of ending -- and never resubmits. A bare gateway 502/503/504
     * with no explicit Connector error body is exactly that case,
     * mirroring the new entry's rule (#341); an explicit error
     * body, a definite status, a stopped/failed task all stay
     * terminal. Only the submit path gets this grace; receipt
     * polling keeps {@link #transientNetwork}.
     */
    static boolean uncertainSubmit(OvsaClient.Failure failure) {
        return transientNetwork(failure)
            || (!failure.explicitError
                && (failure.status == 502 || failure.status == 503
                    || failure.status == 504));
    }

    /**
     * Whether a failed status GET was rate-limited rather than
     * answered (#631): the ticket is already accepted, so a 429
     * here is the gateway throttling the query, not the
     * submit-time queue rejecting a new ticket -- keep polling
     * the same receipt after Retry-After until the deadline
     * instead of reporting the service busy and dropping a draft
     * the receipt can still deliver, mirroring the plan-trip
     * entry (#494). Only a busy classification earns this: a 429
     * carrying an explicit terminal code (classified otherwise,
     * e.g. plan_trip_failed) stays terminal, and a POST 429
     * remains a definite submit rejection -- uncertainSubmit
     * deliberately does not include this grace.
     */
    static boolean rateLimitedPoll(OvsaClient.Failure failure) {
        return failure.status == 429
            && failure.problem == OvsaClient.Problem.BUSY;
    }

    private static boolean transientNetwork(OvsaClient.Failure failure) {
        if ((failure.status == 0 || failure.status == 200 || failure.status == 202)
                && (failure.problem == OvsaClient.Problem.UNAVAILABLE
                    || failure.problem == OvsaClient.Problem.TIMED_OUT)) return true;
        // A bare gateway 502/503/504 with no recognised terminal
        // error body says nothing about the accepted receipt: the
        // gateway in front of the Connector answered for itself
        // (e.g. 503 {"error":"service_unavailable"}). Keep polling
        // the same receipt inside the original deadline instead of
        // discarding the draft, mirroring the plan-trip entry
        // (#151/#397, here #465). An explicit terminal body (native
        // failure, stopped, cancelled) still ends the wait at once,
        // and the POST is never resent: startOnce already ran.
        if (!failure.explicitError
                && (failure.status == 502 || failure.status == 503 || failure.status == 504))
            return true;
        // An unreadable 202 at the exchange layer (wrong content type,
        // truncated bytes) is the same still-awaiting ticket (#480):
        // repoll the original receipt within the deadline, on the
        // acceptance POST as well as on polls — never resubmit, and
        // never confuse it with a damaged final 200 draft.
        return failure.status == 202
            && failure.problem == OvsaClient.Problem.INVALID_REPLY;
    }
}
