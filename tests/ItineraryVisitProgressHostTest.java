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
