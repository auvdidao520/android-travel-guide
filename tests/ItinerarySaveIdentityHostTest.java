package com.example.travelguide.itinerary;

import java.util.List;

/**
 * Regression for issue #163: a save still in flight across rotation left
 * the recreated page able to edit. Replacing the last stop with a
 * same-named place (different id and coordinates) and saving again
 * reused the first save's operation id, and the store judged identity
 * by request/snapshot text only — identical here — so it reported
 * 已保存 while history kept the first route's coordinates.
 *
 * One operation id must therefore only ever vouch for the route it
 * actually stored: same text with a different route is a different
 * save, unless the stored route was later edited in history (then the
 * stored row is still this save, just edited since).
 */
public final class ItinerarySaveIdentityHostTest {
    private static int cases;

    public static void main(String[] args) {
        // #824: a queued write or a process-restoration check owns the
        // current draft until it settles, even when no planner is busy.
        equal(false, ItinerarySaveIdentity.canSubmit(false, true, false));
        equal(false, ItinerarySaveIdentity.canSubmit(false, false, true));
        equal(false, ItinerarySaveIdentity.canSubmit(true, false, false));
        equal(true, ItinerarySaveIdentity.canSubmit(false, false, false));
        cases++;

        String request = "慢慢逛";
        String snapshot = "西湖\n灵隐寺\n龙井村";
        String routeA = "{\"stops\":[\"west\",\"lingyin\",\"longjing-a\"]}";
        String routeB = "{\"stops\":[\"west\",\"lingyin\",\"longjing-b\"]}";

        // Retry of the very same save (rotation dropped the callback):
        // identical text and route is the same save, no second row.
        equal(true, ItinerarySaveIdentity.matches(request, snapshot, false, routeA,
                request, snapshot, false, routeA, false));
        cases++;

        // Issue #163: same names, same text, different last-stop route.
        // The first save's receipt must not vouch for this content.
        equal(false, ItinerarySaveIdentity.matches(request, snapshot, false, routeB,
                request, snapshot, false, routeA, false));
        cases++;

        // A route edited in history after the save landed is still this
        // save; retrying the original content must not conflict.
        equal(true, ItinerarySaveIdentity.matches(request, snapshot, false, routeA,
                request, snapshot, false, routeB, true));
        cases++;

        // Text differences were already a conflict and stay one.
        equal(false, ItinerarySaveIdentity.matches(request, snapshot + "\n茶", false, routeA,
                request, snapshot, false, routeA, false));
        equal(false, ItinerarySaveIdentity.matches("快点", snapshot, false, routeA,
                request, snapshot, false, routeA, false));
        equal(false, ItinerarySaveIdentity.matches(request, snapshot, true, routeA,
                request, snapshot, false, routeA, false));
        cases++;

        // Plans without a route keep the text-only identity they had.
        equal(true, ItinerarySaveIdentity.matches(request, snapshot, false, null,
                request, snapshot, false, null, false));
        equal(false, ItinerarySaveIdentity.matches(request, snapshot, false, routeA,
                request, snapshot, false, null, false));
        cases++;

        // Issue #192: a road result landing after the save re-labels the
        // leg (路线待查询 -> 高德约 7 分钟) without the user editing any
        // stop. Same route, same preferences: still this save, so the
        // store must not conflict and force a duplicate second row.
        String pending = "西湖\n建议步行 · 路线待查询\n灵隐寺";
        String timed = "西湖\n建议步行 · 高德约 7 分钟\n灵隐寺";
        equal(true, ItinerarySaveIdentity.matches(request, timed, false, routeA,
                request, pending, false, routeA, false));
        // A leg label that only appears once the road lands (the save
        // happened while the edited leg had no label yet) is the same.
        equal(true, ItinerarySaveIdentity.matches(request, timed, false, routeA,
                request, "西湖\n灵隐寺", false, routeA, false));
        equal(true, ItinerarySaveIdentity.matches(request,
                "西湖\n建议打车 · 暂无高德路线\n灵隐寺", false, routeA,
                request, "西湖\n建议打车 · 道路待确认\n灵隐寺", false, routeA, false));
        cases++;

        // The road label never vouches for a different route (#163) or
        // for a routeless plan, whose snapshot is its only identity.
        equal(false, ItinerarySaveIdentity.matches(request, timed, false, routeB,
                request, pending, false, routeA, false));
        equal(false, ItinerarySaveIdentity.matches(request, timed, false, null,
                request, pending, false, null, false));
        // Stop/tip text still counts even when the route is unchanged.
        equal(false, ItinerarySaveIdentity.matches(request, timed + "\n提示：带水", false, routeA,
                request, pending, false, routeA, false));
        cases++;

        // Issue #192, session side: the save fingerprint must not move
        // when only a leg label is re-derived from a road result, or
        // 已保存 flips back to 保存行程 on return to the conversation.
        var before = List.of(PlanRow.stop("西湖"),
                PlanRow.transport("建议步行 · 路线待查询"), PlanRow.stop("灵隐寺"));
        var after = List.of(PlanRow.stop("西湖"),
                PlanRow.transport("建议步行 · 高德约 7 分钟"), PlanRow.stop("灵隐寺"));
        var unlabelled = List.of(PlanRow.stop("西湖"), PlanRow.stop("灵隐寺"));
        equal(PlanRow.identityText(before), PlanRow.identityText(after));
        equal(PlanRow.identityText(before), PlanRow.identityText(unlabelled));
        // A stop legally named like a transport label (#113) is a stop:
        // its text stays in the identity.
        var namedLikeLabel = List.of(PlanRow.stop("建议步行 · 路线待查询"),
                PlanRow.stop("灵隐寺"));
        equal(false, PlanRow.identityText(namedLikeLabel)
                .equals(PlanRow.identityText(unlabelled)));
        cases++;

        // Issue #251: the save/edit controls are rebuilt by every render
        // (e.g. road rows syncing on return), so their state must come
        // from the save operation, not from whichever button instance the
        // completion callback captured. While this fingerprint is being
        // saved, a fresh render shows 保存中, disabled, with no edit entry;
        // once saved, a fresh render shows 已保存, disabled, no edit entry.
        var saving = ItinerarySaveIdentity.control("fp", null, "fp", false, true);
        equal("保存中…", saving.saveLabel());
        equal(false, saving.saveEnabled());
        equal(false, saving.editVisible());
        var saved = ItinerarySaveIdentity.control("fp", "fp", null, false, true);
        equal("已保存", saved.saveLabel());
        equal(false, saved.saveEnabled());
        equal(false, saved.editVisible());
        var idle = ItinerarySaveIdentity.control("fp", null, null, false, true);
        equal("保存行程", idle.saveLabel());
        equal(true, idle.saveEnabled());
        equal(true, idle.editVisible());
        // A different fingerprint being saved/saved does not lock this one;
        // reconciling after recreation disables save but keeps editing.
        var other = ItinerarySaveIdentity.control("fp2", "fp", "fp", false, true);
        equal(true, other.saveEnabled());
        equal(true, other.editVisible());
        var reconciling = ItinerarySaveIdentity.control("fp", null, null, true, true);
        equal(false, reconciling.saveEnabled());
        equal(true, reconciling.editVisible());
        var noDraft = ItinerarySaveIdentity.control("fp", null, null, false, false);
        equal(false, noDraft.editVisible());
        cases++;

        // Issue #457: the legacy text plan shows each stop's real
        // arrival window, but the saved history snapshot dropped it
        // (only row text was joined). The history text must keep the
        // window beside its stop, separate from the leg's travel
        // time, and invent no window for rows that carry none.
        var legacy = List.of(
            PlanRow.timedStop("09:00\u201310:00", "西湖"),
            PlanRow.transport("建议步行 · 约 7 分钟"),
            PlanRow.timedStop("10:30\u201311:30", "灵隐寺"));
        equal("09:00\u201310:00 西湖\n建议步行 · 约 7 分钟\n10:30\u201311:30 灵隐寺",
            PlanRow.historyText(legacy));
        var untimed = List.of(PlanRow.stop("西湖"),
            PlanRow.transport("建议步行 · 约 7 分钟"), PlanRow.stop("灵隐寺"));
        equal("西湖\n建议步行 · 约 7 分钟\n灵隐寺", PlanRow.historyText(untimed));
        cases++;

        // Issue #552: saving while a changed leg is still being
        // queried froze the live label 路线待查询 into history and
        // exports forever, even after the road arrived. The snapshot
        // must state what was true at save time instead; a stop that
        // merely carries that text as its name stays untouched.
        var pendingAtSave = List.of(PlanRow.stop("西湖"),
            PlanRow.transport("建议打车 · 路线待查询"), PlanRow.stop("龙井村"));
        equal("西湖\n建议打车 · 保存时未获得用时\n龙井村",
            PlanRow.historyText(pendingAtSave));
        var stopNamedPending = List.of(
            PlanRow.stop("建议打车 · 路线待查询"), PlanRow.stop("龙井村"));
        equal("建议打车 · 路线待查询\n龙井村",
            PlanRow.historyText(stopNamedPending));
        cases++;

        System.out.println("ItinerarySaveIdentityHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
