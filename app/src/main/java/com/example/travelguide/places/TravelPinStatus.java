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

    /** A pin read started (first load or a retry). */
    void loadStarted() {
        load = Load.LOADING;
    }

    /** The pin read succeeded; the list now shows the real pins. */
    void loadSucceeded() {
        load = Load.READY;
    }

    /** The pin read failed; the empty list must not pose as truth. */
    void loadFailed() {
        load = Load.FAILED;
    }

    /** The base map finished loading. Never clears a pin failure. */
    void mapReady() {
        mapReady = true;
    }

    /** Whether tapping the status line should retry the pin read. */
    boolean retryable() {
        return load == Load.FAILED;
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
                return mapReady ? "长按地图可添加标记，也可导入 JSON。"
                    : "原生地图可用后才能长按添加；现在仍能导入和查看已保存标记。";
        }
    }
}
