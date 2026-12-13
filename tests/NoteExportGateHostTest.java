package com.example.travelguide.notes;

/**
 * Regression for issue #698: a note export was still preparing its
 * staging file when the user pressed Home / switched apps. The
 * preparation callback only checked the page was alive, so it
 * launched the system save picker immediately from the background
 * and cleared the preparing state, with no path to present the
 * picker when the user returned. Like the history export (#242),
 * a handoff prepared while paused must be held and released
 * exactly once when the note page resumes.
 */
public final class NoteExportGateHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Prepared while the note page is in front: launch at once.
        NoteExportGate front = new NoteExportGate();
        front.resumed();
        equal(NoteExportGate.Decision.LAUNCH, front.prepared());
        cases++;

        // Prepared after leaving for another app (paused, not
        // destroyed): hold, do not launch from the background.
        // Returning releases the held handoff exactly once.
        NoteExportGate left = new NoteExportGate();
        left.resumed();
        left.paused();
        equal(NoteExportGate.Decision.HOLD, left.prepared());
        equal(false, left.consumeHeldOnResume());
        left.resumed();
        equal(true, left.consumeHeldOnResume());
        equal(false, left.consumeHeldOnResume());
        cases++;

        // A preparation failure landing while away is held the
        // same way, so its notice waits for the page too.
        NoteExportGate failed = new NoteExportGate();
        failed.resumed();
        failed.paused();
        equal(NoteExportGate.Decision.HOLD, failed.prepared());
        failed.resumed();
        equal(true, failed.consumeHeldOnResume());
        cases++;

        // Prepared before the page was ever resumed (still
        // starting, e.g. re-preparing after recreation): hold
        // until the first resume.
        NoteExportGate starting = new NoteExportGate();
        equal(NoteExportGate.Decision.HOLD, starting.prepared());
        starting.resumed();
        equal(true, starting.consumeHeldOnResume());
        cases++;

        // Nothing held: resuming releases nothing.
        NoteExportGate idle = new NoteExportGate();
        idle.resumed();
        equal(false, idle.consumeHeldOnResume());
        cases++;

        System.out.println("NoteExportGateHostTest: "
            + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected
                + "> but was <" + actual + ">");
        }
    }
}
