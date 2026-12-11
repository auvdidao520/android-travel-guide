package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Regression checks for the draft-to-map handoff and place-selection dedupe:
 * a draft finishing while the map page is foreground must be delivered at once,
 * a stale unconsumed preview must be clearable, and same-name places with
 * distinct original IDs must not collapse below the required 3.
 */
final class TripMapPreviewHostTest {
    private static int assertions;

    public static void main(String[] args) {
        var first = new TripMapPreview(null, List.of());
        var second = new TripMapPreview(null, List.of());

        // No listener (map page not foreground): preview waits for take().
        TripMapPreview.publish(first);
        check(TripMapPreview.take() == first, "pending preview taken on resume");
        check(TripMapPreview.take() == null, "take consumes the preview");

        // Listener registered (map page foreground): publish delivers immediately.
        List<TripMapPreview> delivered = new ArrayList<>();
        TripMapPreview.Listener listener = delivered::add;
        TripMapPreview.listen(listener);
        TripMapPreview.publish(first);
        check(delivered.equals(List.of(first)), "foreground map receives the draft at publish time");
        check(TripMapPreview.take() == null, "delivered preview is not left pending");

        // After unlisten, publish falls back to pending again.
        TripMapPreview.unlisten(listener);
        TripMapPreview.publish(second);
        check(delivered.equals(List.of(first)), "unregistered listener receives nothing more");

        // A pending preview is delivered as soon as the map page registers.
        TripMapPreview.listen(listener);
        check(delivered.equals(List.of(first, second)), "pending preview delivered on listen");
        TripMapPreview.unlisten(listener);

        // clear() drops a stale preview so a new selection/request never draws it.
        TripMapPreview.publish(first);
        TripMapPreview.clear();
        check(TripMapPreview.take() == null, "cleared preview is gone");
        List<TripMapPreview> late = new ArrayList<>();
        TripMapPreview.Listener lateListener = late::add;
        TripMapPreview.listen(lateListener);
        check(late.isEmpty(), "cleared preview is not delivered on listen");
        TripMapPreview.unlisten(lateListener);

        // Same display name, distinct original IDs: all 3 survive, aligned.
        var sameName = PlaceSelection.normalize(
            List.of("连锁咖啡", "连锁咖啡", "西湖"),
            List.of("poi-1", "poi-2", "poi-3"), 3);
        check(sameName.names().equals(List.of("连锁咖啡", "连锁咖啡", "西湖")),
            "same-name places with distinct IDs are kept");
        check(sameName.ids().equals(List.of("poi-1", "poi-2", "poi-3")),
            "IDs stay aligned with names");

        // The same original ID twice is one place, however it is named.
        var duplicateId = PlaceSelection.normalize(
            List.of("西湖", "西湖景区", "灵隐寺"),
            List.of("poi-1", "poi-1", "poi-2"), 3);
        check(duplicateId.names().equals(List.of("西湖", "灵隐寺"))
            && duplicateId.ids().equals(List.of("poi-1", "poi-2")),
            "duplicate original ID deduped with its name");

        // Without IDs the name is the only identity available.
        var noIds = PlaceSelection.normalize(List.of("西湖", "西湖", "灵隐寺"), null, 3);
        check(noIds.names().equals(List.of("西湖", "灵隐寺")) && noIds.ids() == null,
            "name dedupe only when no IDs are supplied");

        // Blank entries drop out without breaking name/ID alignment; cap holds.
        var blanks = PlaceSelection.normalize(
            Arrays.asList(" ", "西湖", null, "灵隐寺", "雷峰塔", "断桥"),
            Arrays.asList("poi-0", "poi-1", "poi-x", "poi-2", "poi-3", "poi-4"), 3);
        check(blanks.names().equals(List.of("西湖", "灵隐寺", "雷峰塔"))
            && blanks.ids().equals(List.of("poi-1", "poi-2", "poi-3")),
            "blanks skipped in lockstep and selection capped at 3");

        // Rotation recreates the map page in the same process: the trip already
        // drawn must be retained so the new page redraws the same stops/lines
        // instead of falling back to the default map with no route (#95).
        var drawn = new TripMapPreview(null, List.of(new TripMapPreview.Line(true,
            List.of(new TripMapPreview.Point(30.25, 120.15),
                    new TripMapPreview.Point(30.26, 120.16)))));
        check(TripMapPreview.retained() == null, "nothing retained before a trip is drawn");
        TripMapPreview.retain(drawn);
        check(TripMapPreview.retained() == drawn, "drawn trip retained for page recreation");
        check(TripMapPreview.retained().lines().equals(drawn.lines()),
            "retained trip keeps the real road lines, not a straight-line substitute");

        // A newer drawn trip replaces the retained one.
        TripMapPreview.retain(second);
        check(TripMapPreview.retained() == second, "newer trip replaces the retained trip");

        // A new selection/request clear()s: the superseded trip must not
        // resurrect on the next rotation either.
        TripMapPreview.clear();
        check(TripMapPreview.retained() == null, "clear drops the retained trip too");
        // Issue #87 exact shape: two branches share the display name, the
        // third differs; all three ID/name/coordinate triples survive in
        // selection order, each exactly once, into the dispatched route.
        var shaxian = PlaceSelection.normalize(
            List.of("沙县小吃", "沙县小吃", "沙县小吃(IT公园13幢店)"),
            List.of("poi-a", "poi-b", "poi-c"), 3);
        check(shaxian.names().size() == 3 && shaxian.ids().equals(List.of("poi-a", "poi-b", "poi-c")),
            "issue 87: same-name branches keep the selection at 3");
        var candidates = List.of(
            new ItineraryRoute.Stop("poi-c", "沙县小吃(IT公园13幢店)", 120.03, 30.03),
            new ItineraryRoute.Stop("poi-a", "沙县小吃", 120.01, 30.01),
            new ItineraryRoute.Stop("poi-b", "沙县小吃", 120.02, 30.02));
        var dispatched = ItineraryRoute.ordered(candidates, shaxian.ids());
        check(dispatched != null && dispatched.stops().stream().map(s -> s.id).toList()
                .equals(List.of("poi-a", "poi-b", "poi-c"))
            && dispatched.stops().get(0).longitude == 120.01
            && dispatched.stops().get(1).longitude == 120.02
            && dispatched.stops().get(2).longitude == 120.03,
            "issue 87: dispatched route keeps each ID with its own coordinates, in order");

        // The picker must not offer the same original ID twice: picking both
        // rows plus a third place would normalize back down to 2 and block
        // sending, the same symptom as issue #87. Same-name distinct IDs
        // both stay pickable.
        var options = PlaceSelection.options(
            Arrays.asList("沙县小吃", "沙县小吃", "沙县小吃", " ", "沙县小吃(IT公园13幢店)"),
            Arrays.asList("poi-a", "poi-a", "poi-b", "poi-x", "poi-c"));
        check(options.names().equals(List.of("沙县小吃", "沙县小吃", "沙县小吃(IT公园13幢店)"))
            && options.ids().equals(List.of("poi-a", "poi-b", "poi-c")),
            "picker options dedupe by original ID, not display name");

        // Issue #127: with 31+ saved places the picker must still offer every
        // one (its list scrolls); truncating at 30 made the 31st place
        // visible in the saved list but unpickable for an itinerary. The
        // 31st/32nd rows here share a display name and stay distinct by ID.
        ArrayList<String> manyNames = new ArrayList<>(), manyIds = new ArrayList<>();
        for (int i = 1; i <= 35; i++) {
            manyNames.add(i == 31 || i == 32 ? "沙县小吃" : "地点" + i);
            manyIds.add("poi-" + i);
        }
        var many = PlaceSelection.options(manyNames, manyIds);
        check(many.names().size() == 35 && many.ids().size() == 35,
            "issue 127: all 35 candidates offered, none truncated");
        check(many.names().get(30).equals("沙县小吃") && many.ids().get(30).equals("poi-31")
            && many.names().get(31).equals("沙县小吃") && many.ids().get(31).equals("poi-32")
            && many.ids().get(34).equals("poi-35"),
            "issue 127: 31st place pickable, same-name rows distinct by original ID");
        // Picking the 31st place still lands in a full, aligned 3-selection.
        var picked31 = PlaceSelection.normalize(
            List.of(many.names().get(30), many.names().get(0), many.names().get(34)),
            List.of(many.ids().get(30), many.ids().get(0), many.ids().get(34)), 3);
        check(picked31.names().size() == 3
            && picked31.ids().equals(List.of("poi-31", "poi-1", "poi-35")),
            "issue 127: 31st place selectable into the 3-place selection");

        // A candidate list carrying the identical stop twice (same ID, name
        // and coordinates) is one place, not an ambiguity that voids the
        // whole route; conflicting coordinates for one ID still void it.
        var withIdenticalDuplicate = new ArrayList<>(candidates);
        withIdenticalDuplicate.add(new ItineraryRoute.Stop("poi-a", "沙县小吃", 120.01, 30.01));
        check(ItineraryRoute.ordered(withIdenticalDuplicate, shaxian.ids()) != null,
            "identical duplicate candidate does not void the route");
        var withConflictingDuplicate = new ArrayList<>(candidates);
        withConflictingDuplicate.add(new ItineraryRoute.Stop("poi-a", "沙县小吃", 121.01, 31.01));
        check(ItineraryRoute.ordered(withConflictingDuplicate, shaxian.ids()) == null,
            "conflicting coordinates for one ID still void the route");

        System.out.println("PASS_TRIP_MAP_PREVIEW " + assertions + " assertions");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
