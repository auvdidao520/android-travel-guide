package com.example.travelguide.accounts;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #485: an avatar was picked, then rotation
 * recreated AccountActivity while the background save was still
 * running. The save failed, but its result callback went only to the
 * destroyed instance, so the restored profile kept the old avatar
 * with no failure notice. The one submitted save's outcome must be
 * retained in-process and delivered exactly once to whichever
 * instance is alive when it lands -- without re-reading or
 * re-writing the image to recover the notice.
 */
public final class PendingAvatarSaveHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Failure lands after recreation: the destroyed instance is
        // detached, the recreated one is woken and consumes once.
        PendingAvatarSave failed = new PendingAvatarSave();
        List<String> firstPage = new ArrayList<>();
        Runnable firstWakeup = () -> firstPage.add("woken");
        failed.attach(firstWakeup);
        failed.detach(firstWakeup); // rotation destroys the first page
        List<String> recreatedPage = new ArrayList<>();
        failed.attach(() -> recreatedPage.add("woken"));
        check("not finished before completion", false, failed.isFinished());
        failed.complete(false, "操作失败，请重试。");
        check("recreated page woken on failure", List.of("woken"), recreatedPage);
        check("destroyed page not woken", List.of(), firstPage);
        check("failure retained", false, failed.succeeded());
        check("failure message retained", "操作失败，请重试。", failed.message());
        check("outcome consumed once", true, failed.tryConsume());
        check("outcome not consumed twice", false, failed.tryConsume());
        check("consumed outcome stays consumed", true, failed.isConsumed());

        // Outcome lands before recreation (no listener attached): the
        // recreated page is woken immediately on attach.
        PendingAvatarSave succeeded = new PendingAvatarSave();
        succeeded.complete(true, "头像已保存。");
        List<String> latePage = new ArrayList<>();
        succeeded.attach(() -> latePage.add("woken"));
        check("late attach woken for finished save", List.of("woken"), latePage);
        check("success retained", true, succeeded.succeeded());
        check("success message retained", "头像已保存。", succeeded.message());
        check("success consumed once", true, succeeded.tryConsume());

        // A second completion never overwrites the first outcome: the
        // image was written exactly once.
        PendingAvatarSave once = new PendingAvatarSave();
        once.complete(false, "操作失败，请重试。");
        once.complete(true, "头像已保存。");
        check("first outcome stands", false, once.succeeded());
        check("first message stands", "操作失败，请重试。", once.message());

        // Still running: attach does not wake, nothing to consume yet,
        // and a second pick must stay blocked while it runs.
        PendingAvatarSave running = new PendingAvatarSave();
        List<String> waitingPage = new ArrayList<>();
        running.attach(() -> waitingPage.add("woken"));
        check("running save does not wake", List.of(), waitingPage);
        check("running save not finished", false, running.isFinished());
        check("running save not consumable", false, running.tryConsume());
        check("running save blocks another pick", true, running.isActive());

        // Finished but not yet shown still blocks another pick; once
        // the live page has shown it, picking may resume.
        PendingAvatarSave shown = new PendingAvatarSave();
        shown.complete(true, "头像已保存。");
        check("unshown outcome blocks another pick", true, shown.isActive());
        check("shown outcome consumable", true, shown.tryConsume());
        check("shown outcome no longer active", false, shown.isActive());

        System.out.println("PendingAvatarSaveHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
