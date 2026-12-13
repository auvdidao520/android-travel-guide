package com.example.travelguide.itinerary;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ItineraryVisitProgressHostTest {
    private static int checks;

    public static void main(String[] args) {
        var a = new ItineraryRoute.Stop("A", "同名地点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "同名地点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "下一地点", 120.20, 30.27);
        var d = new ItineraryRoute.Stop("D", "替换地点", 120.25, 30.28);
        var route = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));

        check(route, Set.of(), 0, a);
        check(route, Set.of("B"), 1, a);
        check(route, Set.of("A"), 1, b);
        check(route, Set.of("A", "C"), 2, b);
        check(route.move(2, 0), Set.of("A"), 1, c);
        check(route.replace(0, d), Set.of("A", "B"), 1, d);
        check(route, Set.of("A", "B", "C", "previous-stop"), 3, null);
        check(route, Set.of("A", "B"), 2, c); // Undo reranks from the current order.
        check(route.move(2, 0), Set.of("A", "B"), 2, c);

        Set<String> marked = new HashSet<>(Set.of("B"));
        var snapshot = new ItineraryVisitProgress(route, marked);
        marked.clear();
        require(snapshot.hasVisited("B") && !snapshot.hasVisited("A"), "snapshot must not alias input state");
        // #224: a day layout exists (A, C today; B tomorrow) but reading
        // it back throws, so no schedule order is available. Progress
        // order must be unknown (null) — falling back to route order
        // would name tomorrow's B as the next stop after A is visited.
        require(ItineraryVisitProgress.order(true, List.of(a, c, b), route.stops())
                .equals(List.of(a, c, b)),
            "issue 224: readable layout order wins");
        require(ItineraryVisitProgress.order(true, null, route.stops()) == null,
            "issue 224: unreadable layout means unknown progress, not route order");
        require(ItineraryVisitProgress.order(false, null, route.stops())
                .equals(route.stops()),
            "issue 224: unscheduled trip keeps route order");
        // Issue #367: marking A visited and rotating before the
        // write commits leaves the recreated page reading the old
        // progress. The pending write is carried across recreation
        // and replayed unless the restored read already reflects
        // it; only then may the next stop move past A.
        var pendingMark = new ItineraryVisitProgress.PendingVisit("A", true, "route-json");
        require(!pendingMark.reflectedIn(Set.of()),
            "issue 367: stale restored read does not reflect the pending mark");
        require(pendingMark.reflectedIn(Set.of("A")),
            "issue 367: committed mark needs no replay");
        require(!pendingMark.reflectedIn(null),
            "issue 367: unknown restored progress still replays the pending mark");
        var pendingUnmark = new ItineraryVisitProgress.PendingVisit("A", false, "route-json");
        require(!pendingUnmark.reflectedIn(Set.of("A")),
            "issue 367: stale restored read does not reflect the pending unmark");
        require(pendingUnmark.reflectedIn(Set.of()),
            "issue 367: committed unmark needs no replay");
        require(new ItineraryVisitProgress(List.of(a, b), Set.of("A")).next == b,
            "issue 367: after the pending mark lands the next stop is B");
        // #834: a mark may commit even when its snapshot cannot be delivered.
        var current = pendingMark.outcome(true, false, "route-json");
        require(current == ItineraryVisitProgress.PendingVisit.Outcome.READY,
            "same route may adopt the newly saved day order");
        var reordered = ItineraryVisitProgress.order(true, List.of(a, c, b), route.stops());
        require(new ItineraryVisitProgress(reordered, Set.of("A")).next == c,
            "A marked after B moved to tomorrow: go to C now");
        require(new ItineraryVisitProgress(reordered, Set.of("A", "C")).next == b,
            "use the snapshot's own marks, not those returned by the write");
        var unknown = pendingMark.outcome(true, false, null);
        require(unknown == ItineraryVisitProgress.PendingVisit.Outcome.UNREADABLE
                && unknown.notice.contains("已保存"), "cannot reread a committed visit");
        var moved = pendingUnmark.outcome(true, false, "different");
        require(moved == ItineraryVisitProgress.PendingVisit.Outcome.CHANGED
                && moved.notice.contains("已保存"), "route changed after commit");
        require(pendingMark.outcome(false, false, null)
            == ItineraryVisitProgress.PendingVisit.Outcome.REJECTED, "stale write rejected");
        require(pendingMark.outcome(false, true, null)
            == ItineraryVisitProgress.PendingVisit.Outcome.FAILED, "failed write is retryable");
        System.out.println("PASS_ITINERARY_VISIT_PROGRESS (" + checks + " checks)");
    }

    private static void check(ItineraryRoute route, Set<String> saved, int count, ItineraryRoute.Stop next) {
        var progress = new ItineraryVisitProgress(route, saved);
        require(progress.visited == count, "unexpected count");
        require(progress.next == next, "unexpected next destination");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        checks++;
    }
}
