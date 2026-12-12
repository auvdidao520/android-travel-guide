package com.example.travelguide.itinerary;

import java.util.List;

import static com.example.travelguide.itinerary.RouteEstimate.Mode.DRIVE;
import static com.example.travelguide.itinerary.RouteEstimate.Mode.WALK;

final class ItineraryRoadsHostTest {
    private static int assertions;

    public static void main(String[] args) {
        var a = new ItineraryRoute.Stop("A", "甲", 120.1, 30.1);
        var b = new ItineraryRoute.Stop("B", "乙", 120.2, 30.2);
        var c = new ItineraryRoute.Stop("C", "丙", 120.3, 30.3);
        var route = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));
        var ab = RouteEstimate.segment(route, 0);
        var bc = RouteEstimate.segment(route, 1);
        var ac = new RouteEstimate.Segment(a, c);
        var walkedAB = road(0.01);
        var walkedBC = road(0.02);
        var droveAB = road(0.03);
        var unknown = RouteEstimate.UNAVAILABLE;
        var roads = new ItineraryRoads();

        roads.show(RouteEstimate.segments(route, null));
        check(roads.legCount() == 2 && roads.visible(WALK).isEmpty(), "no fake lines before query");
        check(roads.receive(bc, WALK, walkedBC) && roads.receive(ab, WALK, walkedAB),
            "separate legs are cached despite result order");
        check(roads.visible(WALK).equals(List.of(walkedAB, walkedBC)), "leg geometry is ordered as itinerary");
        check(roads.visible(WALK).get(0).lines().size() == 2, "separate provider fragments are not joined");
        check(roads.visible(DRIVE).isEmpty(), "walking geometry is never used as driving geometry");
        check(roads.receive(ab, DRIVE, droveAB) && roads.visible(DRIVE).equals(List.of(droveAB)),
            "driving mode uses exclusively its own result");
        check(!roads.receive(ac, WALK, walkedAB), "non-adjacent result cannot reach canvas");

        roads.show(RouteEstimate.segments(route.move(0, 2), null)); // B → C still adjacent and directed, A → B is gone.
        check(roads.visible(WALK).equals(List.of(walkedBC)) && roads.visible(DRIVE).isEmpty(),
            "reordering retains only surviving directed legs");
        check(!roads.receive(ab, DRIVE, droveAB), "late result for removed leg ignored");
        roads.show(RouteEstimate.segments(route, null));
        check(roads.visible(WALK).equals(List.of(walkedBC)), "undo does not resurrect pruned geometry");
        roads.receive(ab, WALK, walkedAB);

        var renamed = new ItineraryRoute.Stop(b.id, "乙的新名字", b.longitude, b.latitude);
        roads.show(RouteEstimate.segments(route.replace(1, renamed), null));
        check(roads.visible(WALK).equals(List.of(walkedAB, walkedBC)),
            "coordinate snapshot identity survives replacement object / label changes");
        var moved = new ItineraryRoute.Stop(c.id, c.name, c.longitude + 0.01, c.latitude);
        roads.show(RouteEstimate.segments(route.replace(2, moved), null));
        check(roads.visible(WALK).equals(List.of(walkedAB)) && !roads.receive(bc, WALK, walkedBC),
            "an edited coordinate invalidates only touching legs, even with the same id");
        var otherPoi = new ItineraryRoute.Stop("another", a.name, a.longitude, a.latitude);
        roads.show(RouteEstimate.segments(route.replace(2, moved).replace(0, otherPoi), null));
        check(roads.visible(WALK).isEmpty(), "same coordinates with replacement POI do not inherit results");

        roads.show(RouteEstimate.segments(route, null));
        roads.receive(ab, WALK, walkedAB);
        roads.receive(ab, DRIVE, droveAB);
        roads.receive(bc, WALK, walkedBC);
        check(roads.receive(ab, WALK, new RouteEstimate.Result(120, List.of())) && roads.visible(WALK).size() == 1,
            "a duration with no provider points does not draw a route");
        check(roads.visible(DRIVE).equals(List.of(droveAB)) && roads.visible(WALK).equals(List.of(walkedBC)),
            "empty result affects only its leg and mode");
        check(!roads.receive(ac, DRIVE, unknown), "missing geometry never draws an inferred route");
        check(roads.reset(ab, DRIVE) && roads.visible(DRIVE).isEmpty()
            && roads.visible(WALK).equals(List.of(walkedBC)), "refresh clears queried leg only");

        // #221: querying a second leg while the first is still in flight
        // must not discard the first leg's valid result. Both overlapping
        // queries finish independently and both polylines stay drawn;
        // only a superseded retry of the same leg is rejected.
        roads.clear();
        var estimates = new RouteEstimate();
        var firstLeg = estimates.begin(ab);
        var secondLeg = estimates.begin(bc);
        check(estimates.begin(ab) == null, "issue 221: same leg still cannot double-query");
        check(estimates.finish(firstLeg, WALK, walkedAB)
                && estimates.finish(secondLeg, WALK, walkedBC),
            "issue 221: overlapping legs both accept their results");
        roads.receive(ab, WALK, walkedAB);
        roads.receive(bc, WALK, walkedBC);
        check(roads.visible(WALK).equals(List.of(walkedAB, walkedBC)),
            "issue 221: both legs stay drawn after overlapping queries");
        check(estimates.pending(), "issue 221: drive modes still pending");
        check(estimates.finish(secondLeg, DRIVE, droveAB)
                && estimates.finish(firstLeg, DRIVE, droveAB)
                && !estimates.pending(),
            "issue 221: out-of-order completion settles every leg");
        var retryLeg = estimates.begin(ab);
        check(retryLeg != null && !estimates.finish(firstLeg, WALK, walkedAB),
            "issue 221: superseded same-leg callback still discarded");
        roads.clear();
        check(roads.legCount() == 2 && roads.visible(WALK).isEmpty() && roads.visible(DRIVE).isEmpty(),
            "departure invalidation clears every leg and mode but keeps the route");
        check(roads.receive(ab, WALK, walkedAB) && roads.visible(WALK).equals(List.of(walkedAB)),
            "an explicit query after invalidation can draw again");
        roads.show(RouteEstimate.segments(ItineraryRoute.ordered(List.of(a), List.of("A")), null));
        check(roads.legCount() == 0 && roads.visible(WALK).isEmpty() && roads.visible(DRIVE).isEmpty(),
            "single stop has no road overlays");
        // Issue #210: with B moved to another day, the query offers only
        // A -> C; the map registers that same list, so its geometry is
        // drawn and the cross-day original legs stay rejected.
        var walkedAC = road(0.04);
        roads.show(List.of(ac));
        check(roads.legCount() == 1 && roads.receive(ac, WALK, walkedAC)
            && roads.visible(WALK).equals(List.of(walkedAC)),
            "issue 210: same-day new-neighbour geometry is drawn");
        check(!roads.receive(ab, WALK, walkedAB) && !roads.receive(bc, WALK, walkedBC),
            "issue 210: cross-day original legs are not registered");
        roads.show(List.of());
        check(roads.legCount() == 0 && roads.visible(WALK).isEmpty()
            && !roads.receive(ac, WALK, walkedAC),
            "issue 210: no offered leg means no drawn leg");
        check(new ItineraryRoads().visible(WALK).isEmpty(), "cache does not persist to a new screen");
        // #223: a result callback re-renders with a fresh but content-equal
        // leg list while the segment picker is open. The offered legs are
        // substantively unchanged, so the open picker must stay usable;
        // only a genuinely different leg list invalidates it.
        var offered = RouteEstimate.segments(route, null);
        var rerendered = RouteEstimate.segments(route, null);
        check(offered != rerendered && RouteEstimate.sameLegs(offered, rerendered),
            "issue 223: content-equal leg list keeps the open picker valid");
        check(!RouteEstimate.sameLegs(offered, List.of(bc))
            && !RouteEstimate.sameLegs(offered, List.of())
            && !RouteEstimate.sameLegs(offered, null)
            && RouteEstimate.sameLegs(List.of(), List.of()),
            "issue 223: changed legs still invalidate the picker");
        // Issue #255: addPolyline can return null (the SDK swallows a
        // renderer failure), leaving no line on the map. Such a leg was
        // still counted in "已绘制 1 / 1 段". Only a leg whose every line
        // was actually added counts as drawn, and the status separates
        // "route found" from "road drawn".
        check(ItineraryRoads.legDrawn(List.of(true, true)),
            "issue 255: every line added means the leg is drawn");
        check(!ItineraryRoads.legDrawn(List.of(true, false)),
            "issue 255: one null polyline means the leg is not drawn");
        check(!ItineraryRoads.legDrawn(List.of()),
            "issue 255: no lines means nothing was drawn");
        check(ItineraryRoads.drawStatus(1, 1, 1, "步行")
                .equals("已绘制 1 / 1 段高德步行路线。"),
            "issue 255: fully drawn status unchanged");
        check(ItineraryRoads.drawStatus(0, 1, 1, "步行")
                .equals("已查到 1 / 1 段高德步行路线，其中 0 段已绘制，1 段未能画到地图上，点此重绘。"),
            "issue 638: found-but-undrawn offers an in-place redraw");
        check(ItineraryRoads.drawStatus(1, 2, 3, "驾车")
                .equals("已查到 2 / 3 段高德驾车路线，其中 1 段已绘制，1 段未能画到地图上，点此重绘。"),
            "issue 255: partial draw counts only added legs");
        check(ItineraryRoads.drawStatus(0, 0, 2, "步行")
                .equals("未绘制步行路线，地图只显示站点。"),
            "issue 255: nothing found keeps the stations-only status");

        // Issue #425: the first road result of the current mode may
        // frame the whole route only while the user has not moved
        // the camera. A manually zoomed-in view keeps its framing;
        // the polyline is still added. Later results never refit.
        check(ItineraryRoads.fitOnFirstRoad(true, false),
            "issue 425: untouched camera frames on first road");
        check(!ItineraryRoads.fitOnFirstRoad(true, true),
            "issue 425: manually moved camera is not yanked back");
        check(!ItineraryRoads.fitOnFirstRoad(false, false),
            "issue 425: later road results never refit");

        // Issue #604: roads and stops are checked separately. A
        // null addMarker (second stop missing) must not leave the
        // status reading as a complete success: the drawn road
        // still counts, and the missing stop is named with a
        // redraw affordance.
        check(ItineraryRoads.drawStatus(1, 1, 1, "步行", 1)
                .equals("已绘制 1 / 1 段高德步行路线。有 1 个站点未能画到地图上，点此重绘。"),
            "issue 604: drawn road plus missing stop both reported");
        check(ItineraryRoads.drawStatus(1, 1, 1, "步行", 0)
                .equals("已绘制 1 / 1 段高德步行路线。"),
            "issue 604: complete draw status unchanged");
        check(ItineraryRoads.drawStatus(0, 0, 1, "步行", 2)
                .equals("未绘制步行路线。有 2 个站点未能画到地图上，点此重绘。"),
            "issue 604: no road and missing stops both reported");
        check(ItineraryRoads.drawStatus(0, 1, 1, "驾车", 1)
                .equals("已查到 1 / 1 段高德驾车路线，其中 0 段已绘制，1 段未能画到地图上，点此重绘。"
                    + "有 1 个站点未能画到地图上。"),
            "issue 638: undrawn leg and missing stop share one redraw offer");

        System.out.println("PASS_ITINERARY_ROADS " + assertions + " assertions");
    }

    private static RouteEstimate.Result road(double offset) {
        return new RouteEstimate.Result(500, List.of(
            List.of(new RouteEstimate.Point(30.1, 120.1), new RouteEstimate.Point(30.2, 120.2 + offset)),
            List.of(new RouteEstimate.Point(30.3, 120.3), new RouteEstimate.Point(30.4, 120.4 + offset))));
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        assertions++;
    }
}
