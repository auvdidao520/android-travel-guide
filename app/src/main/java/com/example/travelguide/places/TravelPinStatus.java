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

    /** Whether tapping the status line should retry the pin read. */
    boolean retryable() {
        return load == Load.FAILED || drawRetryable();
    }

    /** Outcome of one pin-file import, handed to the surviving panel. */
    static final class ImportOutcome {
        /** The import operation this outcome settles (#427). */
        final long id;
        final boolean success;
        final String message;

        ImportOutcome(long id, boolean success, String message) {
            this.id = id;
            this.success = success;
            this.message = message;
        }
    }

    // One pin import at a time, process-wide (#427): rotation
    // recreates the panel while the old panel's import is still
    // reading, and the successor's fresh button used to admit a
    // second import whose disabled state the first import's
    // handed-over outcome then released, admitting a third. The
    // gate is held from beginImport until that same operation's
    // outcome is applied, so an outcome only ever settles its own
    // import and no panel can start another meanwhile.
    private static long activeImportId;
    private static long nextImportId;

    /** Begin an import; returns its id, or 0 while one is in flight. */
    static synchronized long beginImport() {
        if (activeImportId != 0) return 0;
        activeImportId = ++nextImportId;
        return activeImportId;
    }

    static synchronized boolean importInFlight() {
        return activeImportId != 0;
    }

    /** Settle import {@code id}; false if it is not the active one. */
    static synchronized boolean finishImport(long id) {
        if (id == 0 || id != activeImportId) return false;
        activeImportId = 0;
        return true;
    }

    // Process-wide handoff (#350): rotation recreates the panel while
    // the old panel's import is still reading the file; the old panel
    // finishes the write but is no longer active, so its outcome is
    // posted here for the new panel to consume exactly once — live
    // if it already exists, otherwise on its next resume. The pins
    // are written once by the old panel; consuming never re-imports.
    private static ImportOutcome pendingImportOutcome;

    static synchronized void postImportOutcome(long id, boolean success, String message) {
        pendingImportOutcome = new ImportOutcome(id, success, message);
    }

    static synchronized ImportOutcome consumeImportOutcome() {
        ImportOutcome outcome = pendingImportOutcome;
        pendingImportOutcome = null;
        return outcome;
    }

    /** Outcome of one submitted add-pin save, handed to the surviving panel. */
    static final class PinSaveOutcome {
        /** The save operation this outcome settles (#570). */
        final long id;
        final boolean success;
        final boolean inserted;
        final double latitude;
        final double longitude;
        final String name;
        final String note;

        PinSaveOutcome(long id, boolean success, boolean inserted, double latitude,
                       double longitude, String name, String note) {
            this.id = id;
            this.success = success;
            this.inserted = inserted;
            this.latitude = latitude;
            this.longitude = longitude;
            this.name = name;
            this.note = note;
        }
    }

    // Process-wide handoff for submitted pin saves (#440), mirroring
    // the import outcome above: rotation recreates the panel while
    // the old panel's write is still queued, so the outcome is
    // posted here for the successor to consume exactly once. Each
    // save carries an operation id (#570): starting a second pin
    // used to overwrite the single running flag and pending
    // outcome, so the first save's late success cleared the second
    // pin's draft and reset its saving flag. Running ids and
    // pending outcomes are per-operation now; an outcome only ever
    // settles its own save, and pinSaveRunning(id) tells a
    // still-queued write apart from process death, where no
    // outcome will ever arrive and the form must be offered back
    // unconfirmed.
    private static final java.util.Set<Long> runningPinSaves =
        new java.util.HashSet<>();
    private static final java.util.ArrayDeque<PinSaveOutcome> pendingPinSaveOutcomes =
        new java.util.ArrayDeque<>();
    private static long nextPinSaveId;

    /** Begin a pin save; returns its operation id. */
    static synchronized long pinSaveStarted() {
        long id = ++nextPinSaveId;
        runningPinSaves.add(id);
        return id;
    }

    static synchronized boolean pinSaveRunning(long id) {
        return id != 0 && runningPinSaves.contains(id);
    }

    /** Whether any pin save is still in flight (#570). */
    static synchronized boolean anyPinSaveRunning() {
        return !runningPinSaves.isEmpty();
    }

    /**
     * Settle save {@code id} without a handed-over outcome (the
     * submitting panel applied it itself); false if not running.
     */
    static synchronized boolean finishPinSave(long id) {
        return id != 0 && runningPinSaves.remove(id);
    }

    static synchronized void postPinSaveOutcome(PinSaveOutcome outcome) {
        runningPinSaves.remove(outcome.id);
        pendingPinSaveOutcomes.addLast(outcome);
    }

    /** Oldest pending outcome, or null; each is consumed once. */
    static synchronized PinSaveOutcome consumePinSaveOutcome() {
        return pendingPinSaveOutcomes.pollFirst();
    }

    /** Pending outcome for save {@code id} only, leaving others queued. */
    static synchronized PinSaveOutcome consumePinSaveOutcome(long id) {
        for (java.util.Iterator<PinSaveOutcome> it = pendingPinSaveOutcomes.iterator();
                it.hasNext();) {
            PinSaveOutcome outcome = it.next();
            if (outcome.id == id) {
                it.remove();
                return outcome;
            }
        }
        return null;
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
