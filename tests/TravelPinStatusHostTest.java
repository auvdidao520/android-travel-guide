package com.example.travelguide.places;

/**
 * Regression for issue #245: on the travel map, a failed local-pin read
 * was overwritten by the base map finishing loading — the failure text
 * was replaced with the normal long-press/import hint while the pin
 * list stayed empty, presenting real saved pins as an empty list.
 * Map readiness must never clear a pin-load failure; the failure stays
 * visible and retryable until a read actually succeeds.
 */
public final class TravelPinStatusHostTest {
    private static int cases;

    public static void main(String[] args) {
        // The reported order: read fails first, base map loads after.
        TravelPinStatus failedFirst = new TravelPinStatus();
        failedFirst.loadStarted();
        failedFirst.loadFailed();
        equal(true, failedFirst.retryable());
        if (!failedFirst.text().contains("失败"))
            throw new AssertionError("failure text: " + failedFirst.text());
        cases++;
        failedFirst.mapReady();
        equal(true, failedFirst.retryable());
        if (!failedFirst.text().contains("失败"))
            throw new AssertionError("map load hid failure: " + failedFirst.text());
        cases++;

        // Retrying shows the read in progress (not the normal hint),
        // and only a successful read restores the normal hint.
        failedFirst.loadStarted();
        equal(false, failedFirst.retryable());
        if (!failedFirst.text().contains("正在读取"))
            throw new AssertionError("retry text: " + failedFirst.text());
        failedFirst.mapReady();
        if (!failedFirst.text().contains("正在读取"))
            throw new AssertionError("map load hid retry: " + failedFirst.text());
        failedFirst.loadSucceeded();
        equal(false, failedFirst.retryable());
        if (!failedFirst.text().contains("长按地图可添加标记"))
            throw new AssertionError("ready hint: " + failedFirst.text());
        cases++;

        // Reverse order: map loads first, then the read fails — the
        // failure still wins over the ready hint.
        TravelPinStatus failedLast = new TravelPinStatus();
        failedLast.mapReady();
        failedLast.loadStarted();
        failedLast.loadFailed();
        equal(true, failedLast.retryable());
        if (!failedLast.text().contains("失败"))
            throw new AssertionError("late failure text: " + failedLast.text());
        cases++;

        // No failure: before the map is ready the hint says pins can
        // still be imported/viewed; after, long-press is offered.
        TravelPinStatus ok = new TravelPinStatus();
        ok.loadStarted();
        ok.loadSucceeded();
        if (!ok.text().contains("原生地图可用后才能长按添加"))
            throw new AssertionError("pre-map hint: " + ok.text());
        ok.mapReady();
        if (!ok.text().contains("长按地图可添加标记"))
            throw new AssertionError("post-map hint: " + ok.text());
        cases++;

        // #350: pin import finishing after rotation recreated the
        // panel: the old panel wrote the pins but its callback saw
        // itself inactive and dropped the result, so the new panel
        // kept the pre-import list with no outcome shown. The outcome
        // is handed over process-wide and consumed exactly once by
        // the surviving panel (live, or on its next resume).
        equal(null, TravelPinStatus.consumeImportOutcome());
        TravelPinStatus.postImportOutcome(0, true, "新增 1 个，已存在 0 个");
        TravelPinStatus.ImportOutcome handed = TravelPinStatus.consumeImportOutcome();
        equal(true, handed.success);
        equal("新增 1 个，已存在 0 个", handed.message);
        equal(null, TravelPinStatus.consumeImportOutcome());
        cases++;

        // Failure outcomes hand over too, and a newer outcome
        // replaces an unconsumed older one instead of stacking.
        TravelPinStatus.postImportOutcome(0, true, "旧结果");
        TravelPinStatus.postImportOutcome(0, false, "未导入：保存标记失败");
        TravelPinStatus.ImportOutcome failed = TravelPinStatus.consumeImportOutcome();
        equal(false, failed.success);
        equal("未导入：保存标记失败", failed.message);
        equal(null, TravelPinStatus.consumeImportOutcome());
        cases++;

        // #427: rotation during import A lets the successor panel
        // start import B; A's handed-over outcome then re-enabled the
        // successor's button while B was still reading, admitting a
        // third import. One import at a time process-wide, and an
        // outcome only settles its own operation: while A is in
        // flight B cannot begin, a stale/foreign outcome cannot
        // release the gate, and only A's own finish frees it.
        equal(false, TravelPinStatus.importInFlight());
        long importA = TravelPinStatus.beginImport();
        if (importA == 0) throw new AssertionError("first import must begin");
        equal(true, TravelPinStatus.importInFlight());
        equal(0L, TravelPinStatus.beginImport());
        equal(false, TravelPinStatus.finishImport(0));
        equal(false, TravelPinStatus.finishImport(importA + 999));
        equal(true, TravelPinStatus.importInFlight());
        TravelPinStatus.postImportOutcome(importA, true, "新增 2 个，已存在 0 个");
        TravelPinStatus.ImportOutcome outcomeA = TravelPinStatus.consumeImportOutcome();
        equal(importA, outcomeA.id);
        equal(true, TravelPinStatus.finishImport(outcomeA.id));
        equal(false, TravelPinStatus.importInFlight());
        // The gate is free again for the next import, with a fresh id.
        long importB = TravelPinStatus.beginImport();
        if (importB == 0 || importB == importA)
            throw new AssertionError("next import needs a fresh id: " + importB);
        equal(true, TravelPinStatus.finishImport(importB));
        equal(false, TravelPinStatus.importInFlight());
        cases++;

        System.out.println("TravelPinStatusHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
