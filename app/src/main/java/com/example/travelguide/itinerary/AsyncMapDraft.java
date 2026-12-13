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
            step = pauseUntilNextPoll(active);
            if (step != null) continue; // Another owner completed the draft (#787).
            if (!active.getAsBoolean()) return null;
            checkTime();
            try {
                step = recordStep(client.checkDraftReceipt(selected, receipt, budgetMs()));
            } catch (OvsaClient.Failure error) {
                step = recordFailure(error, error.retryAfterMs > 0 ? error.retryAfterMs : retryMs);
                if (step == null && active.getAsBoolean()) {
                    report.accept(Progress.RECONNECTING);
                    retryMs = Math.min(8_000, retryMs * 2);
                }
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
                recordStep(client.beginDraftReceipt(selected, goal, receipt, budgetMs()));
            } catch (OvsaClient.Failure failure) {
                if (!uncertainSubmit(failure)) {
                    submitFailure = failure;
                } else if (failure.retryAfterMs > 0) {
                    // Uncertain outcome, but a wait was advertised:
                    // the gateway's bare 503 (#841) or an unreadable
                    // 202 acceptance carrying Retry-After (#826).
                    // The first receipt GET waits it out instead of
                    // asking at once. The window only extends, never
                    // shortens one already promised; no hint keeps
                    // the direct first poll, POST never resent.
                    nextPollAtNanos = Math.max(nextPollAtNanos,
                        System.nanoTime()
                            + TimeUnit.MILLISECONDS.toNanos(failure.retryAfterMs));
                }
            }
        }
        if (submitFailure != null) throw submitFailure;
        // Resuming owners get the latest step, never the submit
        // step again: its hint was consumed by the first owner
        // (#654). Null means the next poll is paced only by the
        // recorded backoff expiry.
        return latestStep;
    }

    // One receipt, one validated draft. A previous page's overlapping
    // poll may finish later, but cannot replace that result (#787).
    // All accesses to latestStep and the poll window hold this monitor.
    private boolean completed() {
        return latestStep != null && latestStep.reply != null;
    }

    private synchronized MapDraftWire.Step recordStep(MapDraftWire.Step step) {
        if (completed()) return latestStep;
        latestStep = step;
        if (completed()) notifyAll(); // Wake a recreated page waiting on an older hint.
        else recordNextPollWait(step.waitMs);
        return step;
    }

    private synchronized MapDraftWire.Step recordFailure(OvsaClient.Failure error, int delayMs)
            throws OvsaClient.Failure {
        if (completed()) return latestStep;
        if (!transientNetwork(error) && !rateLimitedPoll(error)) throw error;
        // Preserve the remaining Retry-After or backoff across recreation (#631, #654).
        latestStep = null;
        recordNextPollWait(delayMs);
        return null;
    }

    // The later advertised deadline wins (#846): a destroyed page's
    // older query can land after the recreated page already recorded
    // a longer Retry-After for the same receipt, and its shorter
    // hint must not shorten the still-valid window -- mirroring the
    // new entry's recordNextPollWait. An elapsed window is in the
    // past, so the fresh hint still takes over; callers hold this
    // monitor (recordStep/recordFailure are synchronized).
    private void recordNextPollWait(int waitMs) {
        nextPollAtNanos = Math.max(nextPollAtNanos,
            System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs));
    }

    /** Return a draft completed while waiting, or null when a poll is due. */
    private synchronized MapDraftWire.Step pauseUntilNextPoll(BooleanSupplier active)
            throws InterruptedException, OvsaClient.Failure {
        while (!completed()) {
            long remaining = nextPollAtNanos - System.nanoTime();
            if (remaining <= 0 || !active.getAsBoolean()) return null;
            long budget = TimeUnit.MILLISECONDS.toNanos(checkTime());
            TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, budget));
        }
        return latestStep;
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
