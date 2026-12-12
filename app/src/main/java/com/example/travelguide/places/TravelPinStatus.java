package com.example.travelguide.places;

/**
 * The travel map's pin-panel status line: local-pin load state kept
 * apart from base-map readiness. Pure Java so the ordering rules can
 * be host-tested without Android.
 *
 * <p>The two states used to share one text view with the map-ready
 * event unconditionally rewriting it, so a pin read that failed
 * before the base map loaded had its failure replaced by the normal
 * long-press/import hint while the list stayed empty — real saved
 * pins presented as an empty list (issue #245). Here map readiness
 * only selects which hint a successful load shows; a failure stays
 * visible and retryable until a read actually succeeds, and a retry
 * in progress says so instead of posing as the normal hint.
 */
final class TravelPinStatus {
    private enum Load { LOADING, READY, FAILED }

    private Load load = Load.LOADING;
    private boolean mapReady;
    /** Coordinate-bearing pins the last draw did not put on the map. */
    private int undrawn;

    /** A pin read started (first load or a retry). */
    void loadStarted() {
        load = Load.LOADING;
        undrawn = 0;
    }

    /** The pin read succeeded; the list now shows the real pins. */
    void loadSucceeded() {
        load = Load.READY;
    }

    /** The pin read failed; the empty list must not pose as truth. */
    void loadFailed() {
        load = Load.FAILED;
        undrawn = 0;
    }

    /**
     * Outcome of drawing the loaded pins (#483): {@code drawn} of the
     * {@code expected} coordinate-bearing pins actually got a marker.
     * A shortfall is its own state — the saved list and the markers
     * that did draw stay, the status line says how many pins are not
     * drawn, and tapping it redraws instead of posing as the normal
     * hint. A complete draw clears it.
     */
    void markersDrawn(int drawn, int expected) {
        undrawn = Math.max(0, expected - drawn);
    }

    /** Whether tapping the status line should redraw the pins. */
    boolean drawRetryable() {
        return load == Load.READY && undrawn > 0;
    }

    /** The base map finished loading. Never clears a pin failure. */
    void mapReady() {
        mapReady = true;
    }

    /** Whether tapping the status line should retry (read or redraw). */
    boolean retryable() {
        return load == Load.FAILED || drawRetryable();
    }

    /** Outcome of one pin-file import, handed to the surviving panel. */
    static final class ImportOutcome {
        final boolean success;
        final String message;

        ImportOutcome(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }

    // Process-wide handoff (#350): rotation recreates the panel while
    // the old panel's import is still reading the file; the old panel
    // finishes the write but is no longer active, so its outcome is
    // posted here for the new panel to consume exactly once — live
    // if it already exists, otherwise on its next resume. The pins
    // are written once by the old panel; consuming never re-imports.
    private static ImportOutcome pendingImportOutcome;

    static synchronized void postImportOutcome(boolean success, String message) {
        pendingImportOutcome = new ImportOutcome(success, message);
    }

    static synchronized ImportOutcome consumeImportOutcome() {
        ImportOutcome outcome = pendingImportOutcome;
        pendingImportOutcome = null;
        return outcome;
    }

    String text() {
        switch (load) {
            case FAILED:
                return "读取本机标记点失败。点此重试。";
            case LOADING:
                return "正在读取本机标记点…";
            default:
                if (undrawn > 0)
                    return "有 " + undrawn + " 个收藏点暂时没画出来，"
                        + "已保存内容仍在列表。点此重新绘制。";
                return mapReady ? "长按地图可添加标记，也可导入 JSON。"
                    : "原生地图可用后才能长按添加；现在仍能导入和查看已保存标记。";
        }
    }
}
