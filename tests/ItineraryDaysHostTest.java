package com.example.travelguide.itinerary;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public final class ItineraryDaysHostTest {
    private static int checks;
    private static void check(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
        checks++;
    }
    private static void rejects(Runnable action) {
        try { action.run(); throw new AssertionError("expected validation failure"); }
        catch (IllegalArgumentException expected) { checks++; }
    }

    public static void main(String[] args) {
        var a = new ItineraryRoute.Stop("A", "西湖", 120.1, 30.1);
        var b = new ItineraryRoute.Stop("B", "灵隐寺", 120.2, 30.2);
        var c = new ItineraryRoute.Stop("C", "收藏", 120.3, 30.3);
        var route = ItineraryRoute.ordered(List.of(a, b, c), List.of("B", "A", "C"));
        var original = ItineraryDays.initial(route);
        check(original.days.size() == 1 && original.days.get(0).date == null
            && original.days.get(0).stopIds.equals(List.of("B", "A", "C")), "legacy default, no invented dates");
        var today = LocalDate.of(2030, 1, 1);
        var tomorrow = today.plusDays(1);
        var two = original.rename(0, "第一天", today, route).add("第二天", tomorrow, route);
        check(two.days.get(0).name.equals("第一天") && two.days.get(1).date.equals(tomorrow), "append and name dated day");
        var moved = two.move("A", 1, route);
        check(moved.dayOf("A") == 1 && two.dayOf("A") == 0, "immutable move");
        check(moved.days.get(0).stopIds.equals(List.of("B", "C")), "unaffected day keeps its order");
        var ordered = moved.move("B", 1, route);
        check(ordered.days.get(1).stopIds.equals(List.of("B","A")), "moved stations follow original itinerary order");
        var restored = ItineraryDays.parse(ordered.json(), route);
        check(restored != null && restored.json().equals(ordered.json()), "roundtrip dates/order");
        check(route.stops().get(0).id.equals("B"), "no route mutation");
        check(!moved.keepsVisited(two, Set.of("A")), "visited stop cannot change day");
        check(moved.keepsVisited(two, Set.of("B")), "unrelated visit unaffected");
        check(!two.rename(0, "以前", today.minusDays(1), route).keepsVisited(two, Set.of("A")), "visited date cannot change");
        check(two.rename(0, "之前", today, route).keepsVisited(two, Set.of("A")), "metadata name allowed");
        check(two.removeEmpty(1, route).days.size() == 1, "drop empty day");
        rejects(() -> moved.removeEmpty(1, route));
        rejects(() -> two.add("错误", today, route));
        rejects(() -> two.add("  ", null, route));
        rejects(() -> two.add("错误", LocalDate.of(10, 1, 1), route));
        rejects(() -> moved.move("fake", 1, route));
        check(ItineraryDays.parse(moved.json().replace("\"A\"", "\"B\""), route) == null, "duplicate stop rejected");
        check(ItineraryDays.parse(moved.json().replace("\"A\"", "\"Fake\""), route) == null, "unknown ID rejected");
        check(ItineraryDays.parse(moved.json().replace("\"A\"", "null"), route) == null, "non-string ID rejected");
        check(ItineraryDays.parse("[{\"name\":\"a\",\"date\":null,\"stops\":[\"B\",\"A\"]}]", route) == null,
            "missing stop rejected");
        var full = original;
        for (int day = 1; day < ItineraryDays.MAX_DAYS; day++) full = full.add("第"+day+"天", null, route);
        var cap = full;
        rejects(() -> cap.add("多余", null, route));
        System.out.println("PASS_ITINERARY_DAYS " + checks + " assertions");
    }
}
