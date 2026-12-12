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
        TravelPinStatus.ImportOutcome saveOutcomeA = TravelPinStatus.consumeImportOutcome();
        equal(importA, saveOutcomeA.id);
        equal(true, TravelPinStatus.finishImport(saveOutcomeA.id));
        equal(false, TravelPinStatus.importInFlight());
        // The gate is free again for the next import, with a fresh id.
        long importB = TravelPinStatus.beginImport();
        if (importB == 0 || importB == importA)
            throw new AssertionError("next import needs a fresh id: " + importB);
        equal(true, TravelPinStatus.finishImport(importB));
        equal(false, TravelPinStatus.importInFlight());
        cases++;

        // Issue #483: two coordinate-bearing pins loaded, the SDK
        // drew only one (null marker). The list still shows both, so
        // the status line must say one pin is not drawn and offer a
        // redraw — not keep the normal hint. A complete redraw
        // restores the hint; a read failure still wins over the draw
        // state, and a fresh read clears the shortfall.
        TravelPinStatus partial = new TravelPinStatus();
        partial.mapReady();
        partial.loadStarted();
        partial.loadSucceeded();
        partial.markersDrawn(1, 2);
        equal(true, partial.drawRetryable());
        equal(true, partial.retryable());
        if (!partial.text().contains("1 个收藏点暂时没画出来")
                || !partial.text().contains("重新绘制"))
            throw new AssertionError("partial draw text: " + partial.text());
        cases++;
        partial.markersDrawn(2, 2);
        equal(false, partial.drawRetryable());
        equal(false, partial.retryable());
        if (!partial.text().contains("长按地图可添加标记"))
            throw new AssertionError("complete draw hint: " + partial.text());
        cases++;
        partial.markersDrawn(0, 2);
        equal(true, partial.drawRetryable());
        partial.loadStarted();
        equal(false, partial.drawRetryable());
        if (!partial.text().contains("正在读取"))
            throw new AssertionError("re-read text: " + partial.text());
        partial.loadFailed();
        equal(false, partial.drawRetryable());
        equal(true, partial.retryable());
        if (!partial.text().contains("读取本机标记点失败"))
            throw new AssertionError("read failure wins: " + partial.text());
        cases++;
        // No coordinate-bearing pins: nothing undrawn, normal hint.
        TravelPinStatus none = new TravelPinStatus();
        none.mapReady();
        none.loadSucceeded();
        none.markersDrawn(0, 0);
        equal(false, none.retryable());
        cases++;


        // #570: pin A submitted, rotation, then pin B started before
        // A's outcome arrived. Saves carry operation ids: A's late
        // success settles only A, B stays running, and neither
        // outcome overwrites the other in the handoff.
        long saveA = TravelPinStatus.pinSaveStarted();
        if (saveA == 0) throw new AssertionError("first pin save must begin");
        equal(true, TravelPinStatus.pinSaveRunning(saveA));
        equal(true, TravelPinStatus.anyPinSaveRunning());
        long saveB = TravelPinStatus.pinSaveStarted();
        if (saveB == 0 || saveB == saveA)
            throw new AssertionError("second pin save needs a fresh id: " + saveB);
        TravelPinStatus.postPinSaveOutcome(new TravelPinStatus.PinSaveOutcome(
            saveA, true, true, 30.24, 120.14, "甲", ""));
        equal(false, TravelPinStatus.pinSaveRunning(saveA));
        equal(true, TravelPinStatus.pinSaveRunning(saveB));
        equal(true, TravelPinStatus.anyPinSaveRunning());
        TravelPinStatus.PinSaveOutcome pinOutcomeA = TravelPinStatus.consumePinSaveOutcome();
        equal(saveA, pinOutcomeA.id);
        equal("甲", pinOutcomeA.name);
        // B's own outcome is still owed and arrives intact.
        TravelPinStatus.postPinSaveOutcome(new TravelPinStatus.PinSaveOutcome(
            saveB, true, true, 30.25, 120.15, "乙", "备注"));
        equal(false, TravelPinStatus.anyPinSaveRunning());
        TravelPinStatus.PinSaveOutcome pinOutcomeB = TravelPinStatus.consumePinSaveOutcome();
        equal(saveB, pinOutcomeB.id);
        equal("乙", pinOutcomeB.name);
        equal(null, TravelPinStatus.consumePinSaveOutcome());
        cases++;
        // A stale/foreign finish cannot release another save, and
        // consuming by id leaves other outcomes queued.
        long saveC = TravelPinStatus.pinSaveStarted();
        long saveD = TravelPinStatus.pinSaveStarted();
        equal(false, TravelPinStatus.finishPinSave(saveC + 999));
        equal(true, TravelPinStatus.pinSaveRunning(saveC));
        TravelPinStatus.postPinSaveOutcome(new TravelPinStatus.PinSaveOutcome(
            saveD, false, false, 30.26, 120.16, "丁", ""));
        TravelPinStatus.postPinSaveOutcome(new TravelPinStatus.PinSaveOutcome(
            saveC, true, true, 30.27, 120.17, "丙", ""));
        equal(saveC, TravelPinStatus.consumePinSaveOutcome(saveC).id);
        equal(saveD, TravelPinStatus.consumePinSaveOutcome().id);
        equal(false, TravelPinStatus.anyPinSaveRunning());
        cases++;

        System.out.println("TravelPinStatusHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
