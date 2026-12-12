package com.example.travelguide.notes;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #400: a note-file import started from the list,
 * then rotation recreated TravelNotesActivity before the background
 * read/parse finished. The failure callback went only to the destroyed
 * instance, so the new page showed the old list with no result and no
 * error. The import outcome must be retained in-process and delivered
 * exactly once to whichever instance is alive when it lands -- without
 * re-running the import (a second run could duplicate a note that
 * actually saved).
 */
public final class PendingNoteImportHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Failure lands after recreation: the destroyed instance is
        // detached, the recreated one is woken and consumes once.
        PendingNoteImport failed = new PendingNoteImport();
        List<String> firstPage = new ArrayList<>();
        Runnable firstWakeup = () -> firstPage.add("woken");
        failed.attach(firstWakeup);
        failed.detach(firstWakeup); // rotation destroys the first page
        List<String> recreatedPage = new ArrayList<>();
        failed.attach(() -> recreatedPage.add("woken"));
        check("no outcome before completion", null, failed.outcome());
        failed.complete(false);
        check("recreated page woken on failure", List.of("woken"), recreatedPage);
        check("destroyed page not woken", List.of(), firstPage);
        check("failure outcome retained", PendingNoteImport.Outcome.FAILURE,
            failed.outcome());
        check("outcome consumed once", true, failed.tryConsume());
        check("outcome not consumed twice", false, failed.tryConsume());

        // Outcome lands before recreation (no listener attached): the
        // recreated page is woken immediately on attach.
        PendingNoteImport succeeded = new PendingNoteImport();
        succeeded.complete(true);
        List<String> latePage = new ArrayList<>();
        succeeded.attach(() -> latePage.add("woken"));
        check("late attach woken for finished import", List.of("woken"), latePage);
        check("success outcome retained", PendingNoteImport.Outcome.SUCCESS,
            succeeded.outcome());
        check("success consumed once", true, succeeded.tryConsume());

        // A second completion never overwrites the first outcome: the
        // import ran exactly once.
        PendingNoteImport once = new PendingNoteImport();
        once.complete(true);
        once.complete(false);
        check("first outcome stands", PendingNoteImport.Outcome.SUCCESS,
            once.outcome());

        // A local save failure (#361) is retained as its own outcome,
        // so the recreated page keeps the storage advice instead of
        // downgrading it to the invalid-file message.
        PendingNoteImport saveFailed = new PendingNoteImport();
        saveFailed.complete(PendingNoteImport.Outcome.SAVE_FAILURE);
        check("save failure outcome retained",
            PendingNoteImport.Outcome.SAVE_FAILURE, saveFailed.outcome());
        check("save failure consumed once", true, saveFailed.tryConsume());

        // A provider read failure (#467) is retained as its own
        // outcome, so the recreated page keeps the retry-the-same-file
        // advice instead of the invalid-JSON message.
        PendingNoteImport readFailed = new PendingNoteImport();
        readFailed.complete(PendingNoteImport.Outcome.READ_FAILURE);
        check("read failure outcome retained",
            PendingNoteImport.Outcome.READ_FAILURE, readFailed.outcome());
        check("read failure consumed once", true, readFailed.tryConsume());

        // Still running: attach does not wake, nothing to consume yet.
        PendingNoteImport running = new PendingNoteImport();
        List<String> waitingPage = new ArrayList<>();
        running.attach(() -> waitingPage.add("woken"));
        check("running import does not wake", List.of(), waitingPage);
        check("running import not consumable", false, running.tryConsume());
        check("running import not consumed", false, running.isConsumed());

        // Issue #478: the list 「重试」 rebuilt the header and cleared
        // busy while an import was still running, re-enabling
        // 「导入游记」 so the same file imported twice with one
        // completion toast. The import gate must be held by the
        // pending import itself -- from start until its outcome is
        // consumed -- independent of list refreshes clearing busy.
        PendingNoteImport gated = new PendingNoteImport();
        check("running import blocks a new import", true, gated.blocksNewImport());
        gated.complete(true);
        check("finished but undelivered import still blocks", true,
            gated.blocksNewImport());
        check("gate outcome consumed once", true, gated.tryConsume());
        check("consumed import releases the gate", false, gated.blocksNewImport());
        // After explicit completion the user may import an independent
        // copy again: a fresh pending import gates only itself.
        PendingNoteImport second = new PendingNoteImport();
        check("independent second import gates itself", true,
            second.blocksNewImport());
        second.complete(false);
        check("second outcome consumed", true, second.tryConsume());
        check("second import releases the gate", false, second.blocksNewImport());

        System.out.println("PendingNoteImportHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
