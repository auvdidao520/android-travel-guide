package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.function.Function;
import java.util.List;

import static com.example.travelguide.itinerary.RouteEstimate.Mode.DRIVE;
import static com.example.travelguide.itinerary.RouteEstimate.Mode.WALK;

final class RouteEstimateHostTest {
    private static int assertions;

    public static void main(String[] args) {
        var a = new ItineraryRoute.Stop("A", "甲", 120.1, 30.1);
        var b = new ItineraryRoute.Stop("B", "乙", 120.2, 30.2);
        var c = new ItineraryRoute.Stop("C", "丙", 120.3, 30.3);
        var route = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));
        var ab = RouteEstimate.segment(route, 0);
        var bc = RouteEstimate.segment(route, 1);
        var ba = RouteEstimate.segment(route.move(1, 0), 0);
        check(ab.from() == a && ab.to() == b && bc.from() == b && bc.to() == c, "only consecutive pairs");
        check(ba.from() == b && ba.to() == a, "direction follows edited order");
        var atSamePoint = new ItineraryRoute.Stop("D", "丁", a.longitude, a.latitude);
        check(new RouteEstimate.Segment(a, atSamePoint).samePoint(), "duplicate point can skip provider");
        check(!ab.samePoint(), "distinct real coordinates");

        // Issue #725: three stops sharing one name offered two
        // identical picker rows ("入口 → 入口") that queried different
        // coordinates. Segment labels carry the map's stop numbers,
        // so each row names the leg it will actually query.
        var westGate = new ItineraryRoute.Stop("W", "入口", 120.10, 30.10);
        var midGate = new ItineraryRoute.Stop("M", "入口", 120.20, 30.20);
        var eastGate = new ItineraryRoute.Stop("E", "入口", 120.30, 30.30);
        var gates = ItineraryRoute.ordered(
            List.of(westGate, midGate, eastGate), List.of("W", "M", "E"));
        var gateLegs = RouteEstimate.segments(gates, null);
        check(gateLegs.size() == 2
                && gateLegs.get(0).label().equals("1. 入口 → 2. 入口")
                && gateLegs.get(1).label().equals("2. 入口 → 3. 入口"),
            "issue 725: same-name legs are told apart by stop number");
        check(gateLegs.get(0).from() == westGate && gateLegs.get(0).to() == midGate
                && gateLegs.get(1).from() == midGate && gateLegs.get(1).to() == eastGate,
            "issue 725: numbering does not change the queried endpoints");
        // Under a saved day layout the numbers are the map's same-day
        // numbers (day-within), matching the pins and timeline.
        var gateDays = ItineraryDays.initial(gates).add("第 2 天", null, gates)
            .move("E", 1, gates);
        var dayLegs = RouteEstimate.segments(gates, gateDays);
        check(dayLegs.size() == 1
                && dayLegs.get(0).label().equals("1-1. 入口 → 1-2. 入口"),
            "issue 725: day layout keeps same-day stop numbers");

        var estimates = new RouteEstimate();
        check(!estimates.pending() && estimates.display().isEmpty(), "no data before an explicit query");
        var first = estimates.begin(ab);
        check(estimates.begin(RouteEstimate.segment(route, 0)) == null, "no duplicate pending query");
        check(estimates.finish(first, WALK, seconds(800)) && estimates.pending(), "one mode independent");
        check(estimates.display().equals("1. 甲 → 2. 乙\n步行：13 分钟 · 驾车：查询中…"), "seconds rounded into local minutes");
        check(!estimates.finish(first, WALK, seconds(60)), "earlier provider result cannot be overwritten");

        var switched = estimates.begin(bc);
        check(estimates.finish(first, DRIVE, seconds(200)),
            "issue 221: earlier leg still finishes after a second leg starts");
        check(estimates.finish(switched, DRIVE, RouteEstimate.UNAVAILABLE), "invalid mode duration becomes unavailable");
        check(estimates.finish(switched, WALK, seconds(41)), "sub-minute result retained");
        check(!estimates.pending() && estimates.display().equals("2. 乙 → 3. 丙\n步行：不到 1 分钟 · 驾车：暂不可用"),
            "provider mode failure does not hide success");

        var retry = estimates.begin(bc);
        check(retry != null && retry != switched, "completed pair can be retried");
        check(!estimates.finish(switched, DRIVE, seconds(600)), "late callback from earlier same-pair request discarded");
        check(estimates.finish(retry, WALK, seconds(0)) && estimates.finish(retry, DRIVE, seconds(0))
            && !estimates.pending(), "timeout settles modes still pending");
        check(!estimates.finish(retry, DRIVE, seconds(1)), "late success after UI timeout ignored");
        estimates.clear();
        check(!estimates.finish(retry, WALK, seconds(300)) && estimates.display().isEmpty(), "edit or departure invalidates");
        var reordered = estimates.begin(ba);
        check(!estimates.finish(retry, DRIVE, seconds(100)) && estimates.finish(reordered, DRIVE, seconds(3911))
            && estimates.display().contains("1 小时 5 分钟"), "new route scoped and long durations readable");

        check(RouteEstimate.providerResult(false, List.of(500L), Long::longValue, ignored -> List.of(), new RouteEstimate.Point(30.10, 120.10), new RouteEstimate.Point(30.20, 120.20)).seconds() == 0,
            "duration only from successful SDK response");
        check(RouteEstimate.providerResult(true, null, Long::longValue, ignored -> List.of(), new RouteEstimate.Point(30.10, 120.10), new RouteEstimate.Point(30.20, 120.20)).seconds() == 0, "missing routes unavailable");
        check(RouteEstimate.providerResult(true, Arrays.asList(null, -90L, 0L), Long::longValue,
            ignored -> List.of(), new RouteEstimate.Point(30.10, 120.10), new RouteEstimate.Point(30.20, 120.20)).seconds() == 0,
            "null and nonpositive routes unavailable");
        var one = new RouteEstimate.Point(30.10, 120.10);
        var two = new RouteEstimate.Point(30.20, 120.20);
        var three = new RouteEstimate.Point(30.25, 120.25);
        var four = new RouteEstimate.Point(30.30, 120.30);
        var invalid = new RouteEstimate.Point(30.30, Double.NaN);
        var selected = RouteEstimate.providerResult(true, Arrays.asList(null, -90L, 600L, 42L), Long::longValue,
            n -> n == 600L ? List.of(List.of(one, two)) : List.of(List.of(three, four)), one, two);
        check(selected.seconds() == 600 && selected.lines().equals(List.of(List.of(one, two))),
            "time and geometry use same first valid provider path");
        // Issue #398: first candidate has a duration but no polyline,
        // a later candidate in the same response is complete. The
        // drawable candidate wins with its own duration; time and
        // geometry are never spliced across candidates.
        var completeLater = RouteEstimate.providerResult(true, List.of(420L, 480L),
            Long::longValue,
            n -> n == 480L ? List.of(List.of(one, two)) : List.of(), one, two);
        check(completeLater.seconds() == 480
                && completeLater.lines().equals(List.of(List.of(one, two))),
            "issue 398: complete later candidate beats duration-only first");
        // All candidates duration-only: keep the first credible
        // duration, invent no line.
        var durationOnly = RouteEstimate.providerResult(true, List.of(420L, 480L),
            Long::longValue, ignored -> List.of(), one, two);
        check(durationOnly.seconds() == 420 && durationOnly.lines().isEmpty(),
            "issue 398: duration-only candidates keep first duration, no line");
        // A complete candidate with no usable duration does not beat a
        // duration-only one.
        var noDurationComplete = RouteEstimate.providerResult(true, List.of(0L, 420L),
            Long::longValue,
            n -> n == 0L ? List.of(List.of(one, two)) : List.of(), one, two);
        check(noDurationComplete.seconds() == 420 && noDurationComplete.lines().isEmpty(),
            "issue 398: geometry without duration is not a usable candidate");
        // Issue #471: a candidate whose last step has no polyline is
        // not a complete drawable route, however good its first steps
        // look. A later complete candidate in the same response wins
        // with its own duration instead of the truncated first one.
        var truncatedFirst = RouteEstimate.providerResult(true, List.of(80L, 180L),
            Long::longValue,
            n -> RouteEstimate.providerGeometry(
                n == 80L
                    ? Arrays.asList(List.of(one, two), List.of())
                    : Arrays.asList(List.of(one, two), List.of(two, three)),
                Function.identity(), Function.identity()), one, three);
        check(truncatedFirst.seconds() == 180
                && truncatedFirst.lines().equals(List.of(List.of(one, two), List.of(two, three))),
            "issue 471: complete later candidate beats truncated first");
        // Only incomplete candidates: keep the first credible
        // duration, draw no partial line and invent no straight one.
        var incompleteOnly = RouteEstimate.providerResult(true, List.of(80L, 90L),
            Long::longValue,
            n -> RouteEstimate.providerGeometry(
                n == 80L
                    ? Arrays.asList(List.of(one, two), List.of())
                    : Arrays.asList(List.of(), List.of(two, three)),
                Function.identity(), Function.identity()), one, three);
        check(incompleteOnly.seconds() == 80 && incompleteOnly.lines().isEmpty(),
            "issue 471: incomplete-only candidates keep duration, no partial line");

        // Issue #594: every step of the first candidate has a valid
        // polyline, but the line ends near the origin, kilometres
        // short of the destination, while a later candidate in the
        // same SDK response reaches it. The truncated line is not a
        // complete route: the complete candidate wins with its own
        // duration and geometry, in either order.
        var nearStart = new RouteEstimate.Point(30.11, 120.11);
        var shortLine = List.of(List.of(one, nearStart));
        var completeLine = List.of(List.of(one, two, four));
        var recovered = RouteEstimate.providerResult(true, List.of(4600L, 2100L),
            Long::longValue,
            n -> n == 4600L ? shortLine : completeLine, one, four);
        check(recovered.seconds() == 2100 && recovered.lines().equals(completeLine),
            "issue 594: complete later candidate beats endpoint-truncated first");
        var completeFirst = RouteEstimate.providerResult(true, List.of(2100L, 4600L),
            Long::longValue,
            n -> n == 2100L ? completeLine : shortLine, one, four);
        check(completeFirst.seconds() == 2100 && completeFirst.lines().equals(completeLine),
            "issue 594: complete first candidate still wins");
        // A line that only covers the destination end is truncated
        // at the origin the same way.
        var farStartLine = List.of(List.of(three, four));
        var farStart = RouteEstimate.providerResult(true, List.of(4600L, 2100L),
            Long::longValue,
            n -> n == 4600L ? farStartLine : completeLine, one, four);
        check(farStart.seconds() == 2100 && farStart.lines().equals(completeLine),
            "issue 594: origin-truncated first candidate does not win");
        // Only truncated candidates: keep the first credible
        // duration like #471, draw no partial line.
        var shortOnly = RouteEstimate.providerResult(true, List.of(4600L),
            Long::longValue, n -> shortLine, one, four);
        check(shortOnly.seconds() == 4600 && shortOnly.lines().isEmpty(),
            "issue 594: truncated-only candidate keeps duration, no partial line");
        // Reasonable road-snap offset at both ends (about 0.5 km)
        // is still the same road, matching the Node lookup (#562).
        var snappedLine = List.of(List.of(
            new RouteEstimate.Point(30.105, 120.10),
            new RouteEstimate.Point(30.295, 120.30)));
        var snapped = RouteEstimate.providerResult(true, List.of(420L),
            Long::longValue, n -> snappedLine, one, four);
        check(snapped.seconds() == 420 && snapped.lines().equals(snappedLine),
            "issue 594: road-snap offset within tolerance still draws");

        var source = new ArrayList<>(Arrays.asList(one, one, two));
        var geometry = RouteEstimate.providerGeometry(Arrays.asList(source, List.of(four, one)),
            Function.identity(), Function.identity());
        check(geometry.equals(List.of(List.of(one, two), List.of(four, one))),
            "keep step and point order without bridging step boundaries");
        source.clear();
        check(geometry.get(0).equals(List.of(one, two)), "geometry does not retain mutable provider lists");
        check(RouteEstimate.providerGeometry(
                Arrays.asList(List.of(one, two), null, List.of(three, four)),
                Function.identity(), Function.identity()).isEmpty(),
            "issue 471: a missing step makes the whole geometry undrawable");
        check(RouteEstimate.providerGeometry(
                List.of(Arrays.asList(one, two, invalid, three, four)),
                Function.identity(), Function.identity()).isEmpty(),
            "issue 471: an invalid point makes the whole geometry undrawable");
        check(RouteEstimate.providerGeometry(List.of(List.of(one)), Function.identity(), Function.identity()).isEmpty(),
            "one point is not a route; never add itinerary endpoints");
        // Issue #722: a complete candidate whose steps are
        // A->B, B->B, B->C. The middle zero-length step's point is
        // exactly where its neighbours already join, so there is
        // no road gap: dropping the whole line kept only the
        // duration, or let a slower complete alternative replace
        // both line and duration. The Node lookup already keeps
        // this candidate; Android must too, with its own duration.
        var joinedSteps = Arrays.asList(List.of(one, two),
            List.of(two, two), List.of(two, three));
        check(RouteEstimate.providerGeometry(joinedSteps,
                Function.identity(), Function.identity())
                .equals(List.of(List.of(one, two), List.of(two, three))),
            "issue 722: joined zero-length step is skipped, road kept whole");
        var joinedFirst = RouteEstimate.providerResult(true, List.of(420L, 600L),
            Long::longValue,
            n -> RouteEstimate.providerGeometry(
                n == 420L ? joinedSteps
                    : Arrays.asList(List.of(one, two), List.of(two, three)),
                Function.identity(), Function.identity()), one, three);
        check(joinedFirst.seconds() == 420
                && joinedFirst.lines().equals(List.of(List.of(one, two), List.of(two, three))),
            "issue 722: joined candidate keeps its own duration and line");
        // Only that exact join may be skipped. A zero-length step
        // anywhere else is a real gap (#471): separated, leading,
        // trailing, or joining only one side all stay undrawable,
        // and no connecting line is invented.
        check(RouteEstimate.providerGeometry(
                Arrays.asList(List.of(one, two), List.of(four, four), List.of(four, three)),
                Function.identity(), Function.identity()).isEmpty(),
            "issue 722: separated zero-length step still fails the road");
        check(RouteEstimate.providerGeometry(
                Arrays.asList(List.of(one, one), List.of(two, three)),
                Function.identity(), Function.identity()).isEmpty(),
            "issue 722: leading zero-length step still fails the road");
        check(RouteEstimate.providerGeometry(
                Arrays.asList(List.of(one, two), List.of(three, three)),
                Function.identity(), Function.identity()).isEmpty(),
            "issue 722: trailing zero-length step still fails the road");
        check(RouteEstimate.providerGeometry(
                Arrays.asList(List.of(one, two), List.of(two, two), List.of(four, three)),
                Function.identity(), Function.identity()).isEmpty(),
            "issue 722: zero-length step not joining the next step fails");
        check(RouteEstimate.providerGeometry(
                Arrays.asList(List.of(one, two), List.of(two, two),
                    List.of(two, two), List.of(two, three)),
                Function.identity(), Function.identity())
                .equals(List.of(List.of(one, two), List.of(two, three))),
            "issue 722: consecutive joined zero-length steps are skipped");
        check(RouteEstimate.providerGeometry(List.of(Collections.nCopies(20_001, one)),
            Function.identity(), Function.identity()).isEmpty(), "oversized geometry unavailable rather than truncated");
        // Issue #463: with a saved day layout the straight-line total
        // covers same-day legs only (day1 A->C, day2 B alone), never
        // the original A->B + B->C cross-day sum. No layout keeps the
        // original adjacency total.
        var layout = ItineraryDays.parse(
            "[{\"name\":\"第一天\",\"date\":null,\"stops\":[\"A\",\"C\"]},"
                + "{\"name\":\"第二天\",\"date\":null,\"stops\":[\"B\"]}]", route);
        check(layout != null, "issue 463: layout parses");
        double sameDay = RouteEstimate.straightTotal(route, layout);
        check(Math.abs(sameDay - RouteEstimate.straightMeters(a, c)) < 0.001,
            "issue 463: total is the same-day leg only");
        double original = RouteEstimate.straightTotal(route, null);
        check(Math.abs(original - (RouteEstimate.straightMeters(a, b)
            + RouteEstimate.straightMeters(b, c))) < 0.001,
            "issue 463: no layout keeps original adjacency total");
        // Issue #568: three stops, query B->C in flight, then the
        // unrelated first stop A is replaced. B->C is the same
        // directed leg with the same endpoint coordinates, so its
        // query must survive the edit and its 420s walk result must
        // still land; a query for a leg that did change is dropped
        // and its late result rejected.
        var edited = new RouteEstimate();
        var bcQuery = edited.begin(bc);
        var abQuery = edited.begin(ab);
        var replacement = new ItineraryRoute.Stop("D", "丁", 120.4, 30.4);
        var newRoute = ItineraryRoute.ordered(List.of(replacement, b, c),
            List.of("D", "B", "C"));
        var dropped = edited.retainLegs(RouteEstimate.segments(newRoute, null));
        check(dropped.equals(List.of(abQuery)),
            "issue 568: only the changed leg's query is dropped");
        check(!edited.finish(abQuery, WALK, seconds(300)),
            "issue 568: changed leg's late result rejected");
        check(edited.finish(bcQuery, WALK, seconds(420)),
            "issue 568: unchanged leg's result still lands");
        check(edited.finish(bcQuery, DRIVE, seconds(600)) && !edited.pending(),
            "issue 568: unchanged leg settles both modes");
        check(edited.display().contains("2. 乙 → 3. 丙") && edited.display().contains("7 分钟"),
            "issue 568: status describes the surviving leg, not querying forever");
        // Same endpoints under fresh Stop objects (re-parsed route)
        // are the same leg; moved coordinates are not.
        var reparsed = new RouteEstimate();
        var bcAgain = reparsed.begin(bc);
        var freshB = new ItineraryRoute.Stop("B", "乙", b.longitude, b.latitude);
        var freshC = new ItineraryRoute.Stop("C", "丙", c.longitude, c.latitude);
        check(reparsed.retainLegs(List.of(new RouteEstimate.Segment(freshB, freshC)))
                .isEmpty() && reparsed.finish(bcAgain, WALK, seconds(420)),
            "issue 568: same id/coordinate endpoints survive re-parse");
        var movedC = new ItineraryRoute.Stop("C", "丙", c.longitude + 0.01, c.latitude);
        check(reparsed.retainLegs(List.of(new RouteEstimate.Segment(freshB, movedC)))
                .equals(List.of(bcAgain)),
            "issue 568: moved endpoint drops the query");

        // Issue #620: saving an unrelated stop change re-reads the
        // route from storage, so the unchanged first leg arrives
        // under fresh Stop objects. Its query is still in flight
        // (retainLegs kept it by endpoint identity), so beginning
        // the same directed leg again must be refused -- otherwise
        // two queries race and the older failure can erase the
        // newer query's road line while its duration stays shown.
        var reread = new RouteEstimate();
        var firstLeg = reread.begin(ab);
        var rereadA = new ItineraryRoute.Stop("A", "甲", a.longitude, a.latitude);
        var rereadB = new ItineraryRoute.Stop("B", "乙", b.longitude, b.latitude);
        var rereadAb = new RouteEstimate.Segment(rereadA, rereadB);
        check(reread.retainLegs(List.of(rereadAb)).isEmpty(),
            "issue 620: unchanged leg query survives the storage re-read");
        check(reread.begin(rereadAb) == null,
            "issue 620: same directed endpoints cannot be queried twice in flight");
        check(reread.finish(firstLeg, WALK, seconds(420)) && reread.pending(),
            "issue 620: the retained query still lands its walk result");
        check(reread.begin(rereadAb) == null,
            "issue 620: a half-settled leg still bars a duplicate query");
        check(reread.finish(firstLeg, DRIVE, RouteEstimate.UNAVAILABLE)
                && !reread.pending(),
            "issue 620: retained query settles both modes");
        var rereadRetry = reread.begin(rereadAb);
        check(rereadRetry != null && rereadRetry != firstLeg,
            "issue 620: a settled leg can be queried again under fresh stops");
        check(!reread.finish(firstLeg, WALK, seconds(60)),
            "issue 620: superseded query cannot overwrite the retry");
        // Direction still matters: B->A is a different leg.
        var rereadBa = new RouteEstimate.Segment(rereadB, rereadA);
        check(reread.begin(rereadBa) != null,
            "issue 620: the reverse leg is its own query");

        System.out.println("PASS_ROUTE_ESTIMATE " + assertions + " assertions");
    }

    private static RouteEstimate.Result seconds(long seconds) {
        return new RouteEstimate.Result(seconds, List.of());
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        assertions++;
    }
}
