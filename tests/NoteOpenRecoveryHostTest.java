package com.example.travelguide.notes;

/**
 * Regression for issue #256: opening one note straight from 「我的」
 * bumps the generation, so the list read started just before it is
 * rejected and only the loading skeleton is on screen. If that direct
 * read then fails transiently, stopping busy and toasting left the
 * skeleton forever with no retry. The recovery decision is pure: a
 * failed open reloads the list (whose own failure branch offers a
 * retry) unless a usable list is already rendered or an editor is
 * open, in which case the current screen stays.
 */
public final class NoteOpenRecoveryHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Direct entry, list never rendered (skeleton only): reload.
        check("skeleton reloads", true,
            NoteRules.reloadListAfterOpenFailure(false, false));
        // Opened from a rendered list: keep that list, toast only.
        check("rendered list kept", false,
            NoteRules.reloadListAfterOpenFailure(true, false));
        // An editor is open: never tear it down for a failed open.
        check("editor kept over skeleton", false,
            NoteRules.reloadListAfterOpenFailure(false, true));
        check("editor kept over list", false,
            NoteRules.reloadListAfterOpenFailure(true, true));

        System.out.println("NoteOpenRecoveryHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
