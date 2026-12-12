package com.example.travelguide.accounts;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #617: 「退出登录」 was submitted, then rotation
 * recreated AccountActivity before the local session clear landed.
 * The recreated page read the still-signed-in session and showed the
 * profile; the original logout then succeeded, but its callback went
 * only to the destroyed instance, so the live page stayed on the
 * profile while already signed out. The one submitted logout's
 * outcome must be retained in-process and delivered exactly once to
 * whichever instance is alive when it lands, so the recreated page
 * refreshes to the real session -- login form after a confirmed
 * clear, profile with the failure shown otherwise -- without ever
 * re-submitting the logout. Mirrors the guest-auth outcome (#602)
 * in the opposite direction.
 */
public final class PendingLogoutHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Success lands after recreation: the destroyed instance is
        // detached, the recreated one is woken and consumes once.
        PendingLogout succeeded = new PendingLogout();
        List<String> firstPage = new ArrayList<>();
        Runnable firstWakeup = () -> firstPage.add("woken");
        succeeded.attach(firstWakeup);
        succeeded.detach(firstWakeup); // rotation destroys the first page
        List<String> recreatedPage = new ArrayList<>();
        succeeded.attach(() -> recreatedPage.add("woken"));
        check("not finished before completion", false, succeeded.isFinished());
        succeeded.complete(true, "已退出登录。");
        check("recreated page woken on success", List.of("woken"), recreatedPage);
        check("destroyed page not woken", List.of(), firstPage);
        check("success retained", true, succeeded.succeeded());
        check("success message retained", "已退出登录。", succeeded.message());
        check("outcome consumed once", true, succeeded.tryConsume());
        check("outcome not consumed twice", false, succeeded.tryConsume());

        // Failure lands after recreation: the recreated page shows
        // the retained failure exactly once and must not assume the
        // session was cleared.
        PendingLogout failed = new PendingLogout();
        List<String> failedPage = new ArrayList<>();
        failed.attach(() -> failedPage.add("woken"));
        failed.complete(false, "操作失败，请重试。");
        check("recreated page woken on failure", List.of("woken"), failedPage);
        check("failure retained", false, failed.succeeded());
        check("failure message retained", "操作失败，请重试。", failed.message());
        check("failure consumed once", true, failed.tryConsume());

        // Logout landed but the original refresh failed: the exact
        // combined message is retained, not a plain success claim.
        PendingLogout refreshFailed = new PendingLogout();
        refreshFailed.complete(true, "已退出登录。个人资料刷新失败，可点重试刷新。");
        List<String> latePage = new ArrayList<>();
        refreshFailed.attach(() -> latePage.add("woken"));
        check("late attach woken for finished logout", List.of("woken"), latePage);
        check("refresh-failure message retained",
            "已退出登录。个人资料刷新失败，可点重试刷新。", refreshFailed.message());

        // A second completion never overwrites the first outcome:
        // the logout was submitted exactly once.
        PendingLogout once = new PendingLogout();
        once.complete(true, "已退出登录。");
        once.complete(false, "操作失败，请重试。");
        check("first outcome stands", true, once.succeeded());
        check("first message stands", "已退出登录。", once.message());

        // Still running: attach does not wake, nothing to consume
        // yet, and a second logout submit stays blocked.
        PendingLogout running = new PendingLogout();
        List<String> waitingPage = new ArrayList<>();
        running.attach(() -> waitingPage.add("woken"));
        check("running logout does not wake", List.of(), waitingPage);
        check("running logout not finished", false, running.isFinished());
        check("running logout not consumable", false, running.tryConsume());
        check("running logout blocks another submit", true, running.isActive());
        check("shown outcome consumable after finish", false, running.isConsumed());

        System.out.println("PendingLogoutHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
