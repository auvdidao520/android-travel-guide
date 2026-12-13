package com.example.travelguide.notes;

/**
 * When a prepared note export may hand off to the system document
 * picker. Pure Java so the ordering rules can be host-tested
 * without Android, mirroring the history export gate (#242).
 *
 * <p>Preparing an export writes a staging file on a background
 * thread; the user may meanwhile press Home or switch apps,
 * leaving the note page paused but alive. Launching the picker
 * then would fire the system save UI from the background and
 * clear the preparing state with no path to present it on return
 * (issue #698), so a handoff prepared while paused is held and
 * released when the note page resumes. The same hold covers a
 * preparation failure notice. A destroyed/finishing page never
 * reaches this gate: the activity drops the result before
 * consulting it.
 */
final class NoteExportGate {
    enum Decision { LAUNCH, HOLD }

    private boolean resumed;
    private boolean held;

    /** The note page came to the front. */
    void resumed() {
        resumed = true;
    }

    /** The note page left the front (Home, another app, picker). */
    void paused() {
        resumed = false;
    }

    /** Export preparation finished (payload ready or failed). */
    Decision prepared() {
        if (resumed) return Decision.LAUNCH;
        held = true;
        return Decision.HOLD;
    }

    /** Whether a handoff is currently held for the next resume. */
    boolean held() {
        return held;
    }

    /**
     * Called from the activity's resume: whether a held handoff
     * may launch now. Consumes the hold so it launches once.
     */
    boolean consumeHeldOnResume() {
        if (!resumed || !held) return false;
        held = false;
        return true;
    }
}
