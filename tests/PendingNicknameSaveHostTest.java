package com.example.travelguide.accounts;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #632: 「保存昵称」 was submitted, then rotation
 * recreated AccountActivity before the write landed. The recreated
 * page read the old record, and the original write's success (or
 * validation failure) was delivered only to the destroyed
 * instance, leaving the live page with no notice and a draft that
 * could not tell the user whether the save landed. The one
 * submitted save's outcome -- with the account and the exact
 * submitted input, so only that draft gives way to the stored
 * value -- must be retained in-process and delivered exactly once
 * to whichever instance is alive when it lands, without ever
 * re-submitting the write. Mirrors the logout outcome (#617).
 */
public final class PendingNicknameSaveHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Success lands after recreation: the destroyed instance is
        // detached, the recreated one is woken and consumes once.
        PendingNicknameSave succeeded = new PendingNicknameSave(7, " 新昵称 ");
        List<String> firstPage = new ArrayList<>();
        Runnable firstWakeup = () -> firstPage.add("woken");
        succeeded.attach(firstWakeup);
        succeeded.detach(firstWakeup); // rotation destroys the first page
        List<String> recreatedPage = new ArrayList<>();
        Runnable newWakeup = () -> recreatedPage.add("woken");
        succeeded.attach(newWakeup);
        check("not finished before completion", false, succeeded.isFinished());
        succeeded.complete(true, "昵称已保存。");
        check("recreated page woken on success", List.of("woken"), recreatedPage);
        check("destroyed page not woken", List.of(), firstPage);
        check("success retained", true, succeeded.succeeded());
        check("success message retained", "昵称已保存。", succeeded.message());
        check("account retained", 7L, succeeded.accountId);
        check("submitted input retained", " 新昵称 ", succeeded.submittedInput);
        check("outcome consumed once", true, succeeded.tryConsume(newWakeup));
        check("outcome not consumed twice", false, succeeded.tryConsume(newWakeup));

        // Validation failure lands after recreation: the recreated
        // page shows the retained reason exactly once and keeps
        // its draft; nothing was written.
        PendingNicknameSave failed = new PendingNicknameSave(7, "坏昵称");
        List<String> failedPage = new ArrayList<>();
        Runnable failedWakeup = () -> failedPage.add("woken");
        failed.attach(failedWakeup);
        failed.complete(false, "昵称不可用。");
        check("recreated page woken on failure", List.of("woken"), failedPage);
        check("failure retained", false, failed.succeeded());
        check("failure message retained", "昵称不可用。", failed.message());
        check("failure consumed once", true, failed.tryConsume(failedWakeup));

        // Save landed but the original refresh failed: the exact
        // combined message is retained, not a plain success claim,
        // and a late attach is woken at once.
        PendingNicknameSave refreshFailed = new PendingNicknameSave(7, "新昵称");
        refreshFailed.complete(true, "昵称已保存。个人资料刷新失败，可点重试刷新。");
        List<String> latePage = new ArrayList<>();
        refreshFailed.attach(() -> latePage.add("woken"));
        check("late attach woken for finished save", List.of("woken"), latePage);
        check("refresh-failure message retained",
            "昵称已保存。个人资料刷新失败，可点重试刷新。", refreshFailed.message());

        // A second completion never overwrites the first outcome:
        // the save was submitted exactly once.
        PendingNicknameSave once = new PendingNicknameSave(7, "新昵称");
        once.complete(true, "昵称已保存。");
        once.complete(false, "操作失败，请重试。");
        check("first outcome stands", true, once.succeeded());
        check("first message stands", "昵称已保存。", once.message());

        // Still running: attach does not wake, nothing to consume
        // yet, and a second save submit stays blocked.
        PendingNicknameSave running = new PendingNicknameSave(7, "新昵称");
        List<String> waitingPage = new ArrayList<>();
        Runnable waitingWakeup = () -> waitingPage.add("woken");
        running.attach(waitingWakeup);
        check("running save does not wake", List.of(), waitingPage);
        check("running save not finished", false, running.isFinished());
        check("running save not consumable", false, running.tryConsume(waitingWakeup));
        check("running save blocks another submit", true, running.isActive());
        check("running save not consumed", false, running.isConsumed());

        // #800: a callback posted before state was saved must not consume
        // the result after hand-off, even before onDestroy runs.
        for (boolean recreate : new boolean[] {true, false}) {
            PendingNicknameSave saved = new PendingNicknameSave(7, " 新昵称 ");
            saved.attach(firstWakeup);
            saved.complete(true, "昵称已保存。");
            saved.detach(firstWakeup);
            check("saved page cannot consume a queued callback", false, saved.tryConsume(firstWakeup));
            Runnable next = recreate ? newWakeup : firstWakeup;
            int before = recreate ? recreatedPage.size() : firstPage.size();
            saved.attach(next);
            check("resumed or recreated page is woken", before + 1,
                recreate ? recreatedPage.size() : firstPage.size());
            if (recreate) check("previous listener cannot consume", false, saved.tryConsume(firstWakeup));
            check("correct listener consumes", true, saved.tryConsume(next));
            check("no double consumption", false, saved.tryConsume(next));
        }

        System.out.println("PendingNicknameSaveHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
