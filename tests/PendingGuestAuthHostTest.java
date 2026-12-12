package com.example.travelguide.accounts;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #602: 「注册并登录」 was submitted, then rotation
 * recreated AccountActivity before the local write landed. The
 * recreated page read the not-yet-signed-in state and showed the
 * registration form again; the original operation then succeeded,
 * but its callback went only to the destroyed instance, so the live
 * page stayed on the form while already signed in. The one submitted
 * operation's outcome must be retained in-process and delivered
 * exactly once to whichever instance is alive when it lands, so the
 * recreated page can refresh to the real session on success and keep
 * the form with the failure shown otherwise -- without saving the
 * password or re-submitting the registration.
 */
public final class PendingGuestAuthHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Success lands after recreation: the destroyed instance is
        // detached, the recreated one is woken and consumes once.
        PendingGuestAuth succeeded = new PendingGuestAuth();
        List<String> firstPage = new ArrayList<>();
        Runnable firstWakeup = () -> firstPage.add("woken");
        succeeded.attach(firstWakeup);
        succeeded.detach(firstWakeup); // rotation destroys the first page
        List<String> recreatedPage = new ArrayList<>();
        succeeded.attach(() -> recreatedPage.add("woken"));
        check("not finished before completion", false, succeeded.isFinished());
        succeeded.complete(true, null);
        check("recreated page woken on success", List.of("woken"), recreatedPage);
        check("destroyed page not woken", List.of(), firstPage);
        check("success retained", true, succeeded.succeeded());
        check("outcome consumed once", true, succeeded.tryConsume());
        check("outcome not consumed twice", false, succeeded.tryConsume());
        check("consumed outcome stays consumed", true, succeeded.isConsumed());

        // Failure lands after recreation: the recreated page keeps
        // its form and shows the retained failure exactly once.
        PendingGuestAuth failed = new PendingGuestAuth();
        List<String> failedPage = new ArrayList<>();
        failed.attach(() -> failedPage.add("woken"));
        failed.complete(false, "该账号已存在。");
        check("recreated page woken on failure", List.of("woken"), failedPage);
        check("failure retained", false, failed.succeeded());
        check("failure message retained", "该账号已存在。", failed.message());
        check("failure consumed once", true, failed.tryConsume());

        // Outcome lands before recreation (no listener attached): the
        // recreated page is woken immediately on attach.
        PendingGuestAuth early = new PendingGuestAuth();
        early.complete(true, null);
        List<String> latePage = new ArrayList<>();
        early.attach(() -> latePage.add("woken"));
        check("late attach woken for finished auth", List.of("woken"), latePage);
        check("early success retained", true, early.succeeded());

        // A second completion never overwrites the first outcome: the
        // registration was submitted exactly once.
        PendingGuestAuth once = new PendingGuestAuth();
        once.complete(true, null);
        once.complete(false, "该账号已存在。");
        check("first outcome stands", true, once.succeeded());
        check("first message stands", null, once.message());

        // Still running: attach does not wake, nothing to consume
        // yet, and a second submit must stay blocked while it runs.
        PendingGuestAuth running = new PendingGuestAuth();
        List<String> waitingPage = new ArrayList<>();
        running.attach(() -> waitingPage.add("woken"));
        check("running auth does not wake", List.of(), waitingPage);
        check("running auth not finished", false, running.isFinished());
        check("running auth not consumable", false, running.tryConsume());
        check("running auth blocks another submit", true, running.isActive());

        // Finished but not yet shown still blocks another submit;
        // once the live page has shown it, submitting may resume.
        PendingGuestAuth shown = new PendingGuestAuth();
        shown.complete(false, "账号或密码不正确。");
        check("unshown outcome blocks another submit", true, shown.isActive());
        check("shown outcome consumable", true, shown.tryConsume());
        check("shown outcome no longer active", false, shown.isActive());

        System.out.println("PendingGuestAuthHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
