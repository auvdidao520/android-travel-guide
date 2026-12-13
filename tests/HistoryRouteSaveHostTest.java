package com.example.travelguide.itinerary;

/**
 * Regression for issue #254: saving a history route edit, then rotating
 * while the write was queued. The recreated page read the old record and
 * restored the pending edit; the original write then landed, but its
 * completion callback was dropped with the destroyed page. Tapping save
 * again CAS-wrote the same route against the stale baseline, updated
 * zero rows, and reported 未能保存 although history already held the new
 * stops. The save decision must recognise "the store already holds
 * exactly the proposed route" as success, without writing again.
 */
public final class HistoryRouteSaveHostTest {
    private static int assertions;

    public static void main(String[] args) {
        String oldRoute = "[{\"id\":\"A\"},{\"id\":\"B\"}]";
        String newRoute = "[{\"id\":\"A\"},{\"id\":\"C\"}]";
        String otherRoute = "[{\"id\":\"A\"},{\"id\":\"D\"}]";

        // The #254 sequence: baseline is the old route, the store already
        // holds the proposed route (the pre-rotation write landed).
        equal(HistoryRouteSave.Decision.ALREADY_SAVED,
            HistoryRouteSave.decide(false, newRoute, oldRoute, newRoute));
        // Ordinary save: store still holds the baseline.
        equal(HistoryRouteSave.Decision.WRITE,
            HistoryRouteSave.decide(false, oldRoute, oldRoute, newRoute));
        // Someone else changed the route meanwhile: a real conflict.
        equal(HistoryRouteSave.Decision.CONFLICT,
            HistoryRouteSave.decide(false, otherRoute, oldRoute, newRoute));
        // No current row is read once a saved layout is known (#821).
        equal(HistoryRouteSave.Decision.READ_ONLY,
            HistoryRouteSave.decide(true, null, oldRoute, newRoute));
        // A saved day layout freezes the route even if it already matches.
        equal(HistoryRouteSave.Decision.READ_ONLY,
            HistoryRouteSave.decide(true, newRoute, oldRoute, newRoute));
        equal(HistoryRouteSave.Decision.READ_ONLY,
            HistoryRouteSave.decide(true, oldRoute, oldRoute, newRoute));
        // Missing stored route is never claimed as already saved.
        equal(HistoryRouteSave.Decision.CONFLICT,
            HistoryRouteSave.decide(false, null, oldRoute, newRoute));

        // Issue #444: a real conflict (baseline A, stored B, proposed C,
        // all different) must not be reported as retryable -- retrying
        // with baseline A can never write. The message must say the
        // route changed elsewhere, the edit is kept unsaved on this
        // page, and the user must reopen to see B before re-applying C;
        // it must never promise that a plain retry will save.
        String conflict = HistoryRouteSave.failureMessage(true);
        check(conflict != null && conflict.contains("已被其他编辑更新"), "conflict named");
        check(conflict.contains("未保存") && conflict.contains("重新打开"), "conflict keeps edit, asks reopen");
        check(!conflict.contains("请重试"), "conflict never promises retry");
        // A transient storage failure keeps the retryable wording.
        String transientFailure = HistoryRouteSave.failureMessage(false);
        check(transientFailure != null && transientFailure.contains("请重试"), "transient stays retryable");
        check(!transientFailure.equals(conflict), "conflict and transient differ");

        // Issue #459: editing stop order/places in the history map
        // must not overwrite an explicitly given (e.g. imported)
        // title with the auto-generated stop summary. Only a stored
        // title that IS the old route's summary follows the edit.
        equal("爸妈周末慢游", HistoryRouteSave.titleAfterEdit(
            "爸妈周末慢游", "西湖 · 灵隐寺", "灵隐寺 · 西湖"));
        equal("灵隐寺 · 西湖", HistoryRouteSave.titleAfterEdit(
            "西湖 · 灵隐寺", "西湖 · 灵隐寺", "灵隐寺 · 西湖"));
        // Unknown old summary: preserve, never guess a rename.
        equal("爸妈周末慢游", HistoryRouteSave.titleAfterEdit(
            "爸妈周末慢游", null, "灵隐寺 · 西湖"));

        System.out.println("PASS_HISTORY_ROUTE_SAVE " + assertions + " assertions");
    }

    private static void check(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
        assertions++;
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
        assertions++;
    }
}
