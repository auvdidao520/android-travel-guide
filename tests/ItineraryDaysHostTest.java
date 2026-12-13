package com.example.travelguide.itinerary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
        // Issue #656: a day name of only full-width spaces (U+3000,
        // Chinese IME) is blank exactly like half-width spaces.
        // trim() misses U+3000, so it saved as an invisible name and
        // the stored layout then locked the route read-only.
        rejects(() -> original.rename(0, "\u3000\u3000", null, route));
        rejects(() -> original.rename(0, " \u3000 ", null, route));
        rejects(() -> original.add("\u3000", null, route));
        check(ItineraryDays.parse(
            "[{\"name\":\"\u3000\u3000\",\"date\":null,\"stops\":[\"B\",\"A\",\"C\"]}]",
            route) == null,
            "issue 656: stored full-width-blank day name does not parse back");
        check(original.rename(0, "\u3000湖边\u3000", null, route)
                .days.get(0).name.equals("湖边"),
            "issue 656: full-width padding around a real name is stripped");
        // Issue #334: the date picker must suggest a date the layout can
        // actually save. A middle undated day gets the gap between its
        // dated neighbours, never last-date-plus-one; with no legal gap
        // the suggestion is null so the UI explains instead of filling
        // an impossible default. Appending still suggests last + 1.
        var jan1 = LocalDate.of(2030, 1, 1);
        var gap = original.rename(0, "第一天", jan1, route)
            .add("第二天", null, route).add("第三天", jan1.plusDays(2), route);
        check(jan1.plusDays(1).equals(gap.suggestedDate(1, today)),
            "issue 334: middle day suggested inside the neighbour gap");
        check(gap.rename(1, "第二天", gap.suggestedDate(1, today), route) != null,
            "issue 334: suggested middle date is saveable");
        var tight = original.rename(0, "第一天", jan1, route)
            .add("第二天", null, route).add("第三天", jan1.plusDays(1), route);
        check(tight.suggestedDate(1, today) == null,
            "issue 334: no legal gap yields no suggestion");
        check(jan1.plusDays(3).equals(gap.suggestedDate(3, today)),
            "issue 334: appended day still suggests last date plus one");
        var headless = original.add("第二天", jan1.plusDays(2), route);
        check(jan1.plusDays(1).equals(headless.suggestedDate(0, today)),
            "issue 334: undated first day suggested before the next date");
        check(original.suggestedDate(0, null) == null,
            "issue 334: no dated neighbour yields no suggestion without a fallback");
        // #847: clearing only edits the open form, not the underlying day.
        var lone = original.rename(0, "第一天", jan1, route);
        check(tomorrow.equals(lone.suggestedDate(0, tomorrow)),
            "issue 847: clearing the only date allows reselecting");
        var middleOnly = original.add("第二天", jan1, route).add("第三天", null, route);
        check(tomorrow.equals(middleOnly.suggestedDate(1, tomorrow))
                && jan1.equals(middleOnly.days.get(1).date),
            "issue 847: ignore only the current day and do not mutate the draft");
        check(today.equals(original.suggestedDate(0, today)),
            "issue 847: no dates still opens the picker at its fallback");
        var last = original.rename(0, "末日", LocalDate.of(2200, 12, 31), route);
        check(last.suggestedDate(1, today) == null,
            "issue 847: no fallback past the maximum date");
        var moved = two.move("A", 1, route);
        check(moved.dayOf("A") == 1 && two.dayOf("A") == 0, "immutable move");
        check(moved.days.get(0).stopIds.equals(List.of("B", "C")), "unaffected day keeps its order");
        var ordered = moved.move("B", 1, route);
        check(ordered.days.get(1).stopIds.equals(List.of("B","A")), "moved stations follow original itinerary order");
        var restored = ItineraryDays.parse(ordered.json(), route);
        check(restored != null && restored.json().equals(ordered.json()), "roundtrip dates/order");
        check(route.stops().get(0).id.equals("B"), "no route mutation");
        // Issue #196: once the save transaction commits, the page must
        // advance its version token to what was actually stored even if
        // the read-back fails, instead of retrying with the stale token
        // and hitting a bogus version conflict. The stored form is the
        // layout JSON, except the restored single day, whose row is
        // deleted and whose token is therefore null.
        check(moved.storedJson(route).equals(moved.json()),
            "issue 196: committed multi-day token is the stored JSON");
        check(ItineraryDays.parse(moved.storedJson(route), route).json().equals(moved.json()),
            "issue 196: committed token round-trips to the saved layout");
        check(ItineraryDays.initial(route).storedJson(route) == null,
            "issue 196: restored single day token is null, matching the deleted row");
        var renamedSingle = ItineraryDays.initial(route).rename(0, "湖边", null, route);
        check(renamedSingle.storedJson(route).equals(renamedSingle.json()),
            "issue 196: named single day is a real stored layout, not the initial one");
        check(!moved.keepsVisited(two, Set.of("A")), "visited stop cannot change day");
        check(moved.keepsVisited(two, Set.of("B")), "unrelated visit unaffected");
        check(!two.rename(0, "以前", today.minusDays(1), route).keepsVisited(two, Set.of("A")), "visited date cannot change");
        check(two.rename(0, "之前", today, route).keepsVisited(two, Set.of("A")), "metadata name allowed");
        check(two.removeEmpty(1, route).days.size() == 1, "drop empty day");
        // Issue #721: days named by the default 第 1/2/3 天, the
        // empty middle day removed, then a new day added. Naming
        // the new day by count+1 produced a second 第 3 天, so two
        // different days shared one switcher label even after
        // saving and reopening. The default name must be one no
        // existing day already uses, without renaming any
        // user-written title.
        var numbered = original.add("第 2 天", null, route)
            .add("第 3 天", null, route).move("A", 2, route);
        var middleRemoved = numbered.removeEmpty(1, route);
        check(middleRemoved.days.size() == 2
                && middleRemoved.days.get(1).name.equals("第 3 天"),
            "issue 721: removing the empty middle day keeps the rest");
        check(!middleRemoved.defaultName().equals("第 3 天")
                && !middleRemoved.defaultName().equals("第 1 天"),
            "issue 721: default name never collides with an existing day");
        var regrown = middleRemoved.add(middleRemoved.defaultName(), null, route);
        check(regrown.days.stream().map(day -> day.name).distinct().count() == 3,
            "issue 721: regrown layout has three distinct day names");
        check(ItineraryDays.parse(regrown.json(), route).days.stream()
                .map(day -> day.name).distinct().count() == 3,
            "issue 721: distinct names survive save and reopen");
        check(original.defaultName().equals("第 2 天"),
            "issue 721: plain append still suggests the next number");
        var handwritten = original.rename(0, "湖边", null, route)
            .add("第 2 天", null, route);
        check(!handwritten.defaultName().equals("第 2 天")
                && handwritten.days.get(0).name.equals("湖边"),
            "issue 721: a handwritten 第 2 天 is avoided, never renamed");
        // Issue #97: removing an empty day before a visited stop's day only
        // shifts its index; the visited day itself (name/date/stops) is intact.
        var dayAfter = tomorrow.plusDays(1);
        var three = two.add("第三天", dayAfter, route).move("A", 2, route);
        var dropped = three.removeEmpty(1, route);
        check(dropped.keepsVisited(three, Set.of("A")), "remove empty day before dated visited day");
        check(dropped.days.get(dropped.dayOf("A")).date.equals(dayAfter)
            && dropped.days.get(0).stopIds.equals(List.of("B", "C")), "visited date and other stops unchanged");
        var undated = original.add("第二天", null, route).add("第三天", null, route).move("A", 2, route);
        check(undated.removeEmpty(1, route).keepsVisited(undated, Set.of("A")),
            "remove empty day before undated visited day");
        check(three.rename(2, "改名", dayAfter, route).removeEmpty(1, route).keepsVisited(three, Set.of("A")),
            "rename visited day and remove empty day before it");
        check(dropped.add("第四天", dayAfter.plusDays(1), route).keepsVisited(three, Set.of("A")),
            "remove empty day before visited day, then add a day");
        // Issue #365: blank day first, dated visited day second.
        // Removing the blank day, renaming the visited day (same
        // date, same stops) and appending a new blank day restores
        // the original day count; the visited stop never moved and
        // its date never changed, so every step stays allowed.
        var blankFirst = ItineraryDays.parse(
            "[{\"name\":\"空白日\",\"date\":\"2030-01-01\",\"stops\":[]},"
            + "{\"name\":\"湖边\",\"date\":\"2030-01-02\",\"stops\":[\"B\",\"A\",\"C\"]}]",
            route);
        var renamedVisited = blankFirst.removeEmpty(0, route)
            .rename(0, "改名后的湖边", LocalDate.of(2030, 1, 2), route);
        check(renamedVisited.keepsVisited(blankFirst, Set.of("A")),
            "issue 365: remove blank day and rename dated visited day");
        var blankAgain = renamedVisited.add("新空白日", LocalDate.of(2030, 1, 3), route);
        check(blankAgain.days.size() == blankFirst.days.size()
                && blankAgain.dayOf("A") == 0
                && blankAgain.days.get(0).date.equals(LocalDate.of(2030, 1, 2)),
            "issue 365: appended blank day restores the day count");
        check(blankAgain.keepsVisited(blankFirst, Set.of("A")),
            "issue 365: rename dated visited day then add blank day is not a move");
        check(!blankFirst.move("A", 0, route).keepsVisited(blankFirst, Set.of("A")),
            "issue 365: moving visited stop into the earlier blank day stays blocked");
        // Without a date the day name is the only identity pin, so
        // the same remove/rename/add shape stays blocked undated.
        var undatedBlankFirst = ItineraryDays.parse(
            "[{\"name\":\"空白日\",\"date\":null,\"stops\":[]},"
            + "{\"name\":\"湖边\",\"date\":null,\"stops\":[\"B\",\"A\",\"C\"]}]",
            route);
        check(!undatedBlankFirst.removeEmpty(0, route)
                .rename(0, "改名后的湖边", null, route)
                .add("新空白日", null, route)
                .keepsVisited(undatedBlankFirst, Set.of("A")),
            "issue 365: undated rename after removing a day stays blocked");
        var emptied = two.move("A", 1, route).move("B", 1, route).move("C", 1, route);
        check(emptied.removeEmpty(0, route).keepsVisited(two.move("A", 1, route), Set.of("A")),
            "remove day emptied of unvisited stops before visited day");
        // Genuinely moving a visited stop to another day stays blocked,
        // including between undated days and into an earlier empty day.
        var undatedTwo = original.add("第二天", null, route);
        check(!undatedTwo.move("A", 1, route).keepsVisited(undatedTwo, Set.of("A")),
            "visited stop cannot move to a later undated day");
        var visitedLater = undatedTwo.move("B", 1, route).move("A", 1, route).move("C", 1, route);
        check(!visitedLater.move("A", 0, route).keepsVisited(visitedLater, Set.of("A")),
            "visited stop cannot move into an earlier empty undated day");
        check(!three.move("A", 1, route).keepsVisited(three, Set.of("A")),
            "visited stop cannot move into an earlier empty dated day");
        // Issue #165: restoring the single day must not merge an undated
        // visited stop into an earlier, non-empty day. Only a truly empty
        // day before it may disappear; no visited stop means no restriction.
        var pair = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
        var lakeside = ItineraryDays.initial(pair).rename(0, "湖边", null, pair)
            .add("寺庙", null, pair).move("B", 1, pair);
        var single = ItineraryDays.initial(pair);
        check(lakeside.days.get(0).stopIds.equals(List.of("A"))
            && lakeside.days.get(1).stopIds.equals(List.of("B")), "undated two-day layout");
        check(!single.keepsVisited(lakeside, Set.of("B")),
            "restore single day cannot merge undated visited stop into earlier day");
        check(single.keepsVisited(lakeside, Set.of()),
            "restore single day without visited stops unaffected");
        var sameName = single.add("第 1 天", null, pair).move("B", 1, pair);
        check(!single.keepsVisited(sameName, Set.of("B")),
            "restore single day blocked even when undated days share a name");
        var emptyFirst = single.add("寺庙", null, pair).move("A", 1, pair).move("B", 1, pair);
        check(emptyFirst.removeEmpty(0, pair).keepsVisited(emptyFirst, Set.of("B")),
            "remove truly empty day before undated visited day");
        check(single.keepsVisited(emptyFirst, Set.of("B")),
            "restore single day after only an empty day before visited day");
        // Issue #712: in one edit, move both unvisited stops out of
        // the undated 湖边 into the undated 寺庙 holding the visited
        // 灵隐寺, then remove the now-empty 湖边. The visited day
        // keeps its name, date and stop; only its index shifts.
        // The guard compared against the saved layout, where 湖边
        // was not yet empty, and misread the shift as moving the
        // visited stop. Each draft step and the final layout must
        // pass, while a one-jump restore merging the visited stop
        // into another day stays blocked.
        var trio = ItineraryRoute.ordered(List.of(
            new ItineraryRoute.Stop("X", "西湖", 120.1, 30.1),
            new ItineraryRoute.Stop("Y", "灵隐寺", 120.2, 30.2),
            new ItineraryRoute.Stop("Z", "龙井村", 120.3, 30.3)),
            List.of("X", "Y", "Z"));
        var lakesideTemple = ItineraryDays.parse(
            "[{\"name\":\"湖边\",\"date\":null,\"stops\":[\"X\",\"Z\"]},"
            + "{\"name\":\"寺庙\",\"date\":null,\"stops\":[\"Y\"]}]", trio);
        var emptiedLakeside = lakesideTemple.move("X", 1, trio).move("Z", 1, trio);
        check(emptiedLakeside.days.get(0).stopIds.isEmpty()
            && emptiedLakeside.keepsVisited(lakesideTemple, Set.of("Y")),
            "issue 712: moving unvisited stops out keeps visited day");
        var templeOnly = emptiedLakeside.removeEmpty(0, trio);
        check(templeOnly.keepsVisited(lakesideTemple, Set.of("Y")),
            "issue 712: remove day emptied in same draft before undated visited day");
        check(templeOnly.days.size() == 1
            && templeOnly.days.get(0).name.equals("寺庙")
            && templeOnly.days.get(0).date == null
            && templeOnly.days.get(0).stopIds.equals(List.of("X", "Y", "Z")),
            "issue 712: visited day name, date and membership unchanged");
        check(!ItineraryDays.initial(trio).keepsVisited(lakesideTemple, Set.of("Y")),
            "issue 712: restore single day still cannot merge visited stop");
        check(!ItineraryDays.initial(trio)
                .keepsVisitedOnRestore(lakesideTemple, Set.of("Y")),
            "issue 712: restore guard blocks the one-jump merge");
        // The emptied-day explanation needs the visited day's name
        // as a unique identity pin and a day actually gone: renaming
        // it in the same draft, restoring the day count, or an
        // earlier day sharing its name all stay blocked undated.
        check(!templeOnly.rename(0, "新寺庙", null, trio)
                .keepsVisited(lakesideTemple, Set.of("Y")),
            "issue 712: rename visited day after emptied removal stays blocked");
        check(!templeOnly.add("新空白日", null, trio)
                .keepsVisited(lakesideTemple, Set.of("Y")),
            "issue 712: appended day restoring count stays blocked undated");
        var duplicateTemple = ItineraryDays.parse(
            "[{\"name\":\"寺庙\",\"date\":null,\"stops\":[\"X\",\"Z\"]},"
            + "{\"name\":\"寺庙\",\"date\":null,\"stops\":[\"Y\"]}]", trio);
        check(!duplicateTemple.move("X", 1, trio).move("Z", 1, trio)
                .removeEmpty(0, trio).keepsVisited(duplicateTemple, Set.of("Y")),
            "issue 712: shared day name cannot pin visited day identity");
        // Restore is a single jump with no emptying step, so it may
        // not borrow the emptied-day explanation even when the
        // visited day already carries the single day's name; only a
        // truly empty earlier day lets it through (#165).
        var firstDayVisited = ItineraryDays.parse(
            "[{\"name\":\"湖边\",\"date\":null,\"stops\":[\"X\",\"Z\"]},"
            + "{\"name\":\"第 1 天\",\"date\":null,\"stops\":[\"Y\"]}]", trio);
        check(!ItineraryDays.initial(trio)
                .keepsVisitedOnRestore(firstDayVisited, Set.of("Y")),
            "issue 712: restore cannot merge into visited day by name alone");
        check(single.keepsVisitedOnRestore(emptyFirst, Set.of("B")),
            "issue 712: restore after only an empty day before visited day");
        // A move and actual deletion can produce the same positions
        // as discarding an unrelated preceding empty day (#860).
        var withEmpty = ItineraryDays.parse(
            "[{\"name\":\"湖边\",\"date\":null,\"stops\":[]},"
            + "{\"name\":\"寺庙\",\"date\":null,\"stops\":[\"Y\"]},"
            + "{\"name\":\"博物馆\",\"date\":null,\"stops\":[\"X\",\"Z\"]}]", trio);
        var editing = withEmpty.beginEdit(trio);
        var movedAndRemoved = editing.move("Y", 0, trio).removeEmpty(1, trio);
        check(movedAndRemoved.keepsVisited(withEmpty, Set.of("Y")),
            "old positional check alone confuses the surviving first day with the deleted second day");
        check(!movedAndRemoved.keepsEditedVisited(withEmpty, Set.of("Y")),
            "saved visit cannot move to the empty day that actually survived");
        check(movedAndRemoved.keepsEditedVisited(withEmpty, Set.of()),
            "the same move remains valid when the station is unvisited");
        var legitimatelyShifted = editing.removeEmpty(0, trio);
        check(legitimatelyShifted.keepsEditedVisited(withEmpty, Set.of("Y")),
            "deleting the original preceding empty day leaves the visited day intact");
        var reconstructed = ItineraryDays.parse(legitimatelyShifted.json(), trio)
            .withEditOrigins(trio, legitimatelyShifted.editOrigins(), withEmpty.days.size());
        check(reconstructed.keepsEditedVisited(withEmpty, Set.of("Y")),
            "rotation with the exact original identity preserves normal saves");
        for (int[] origins : new int[][]{null, {0, 0}, {2, 1}, {0, 3}, {-1, 2}, {1}}) {
            check(!reconstructed.withEditOrigins(trio, origins, withEmpty.days.size())
                    .keepsEditedVisited(withEmpty, Set.of("Y")),
                "missing or invalid restoration identity never guesses a visited day");
        }
        check(reconstructed.json().equals(legitimatelyShifted.json()),
            "transient provenance does not change saved/exported layout JSON");
        var moreDays = withEmpty.add("另一个空日", null, trio);
        var extraEmpty = moreDays.beginEdit(trio);
        check(extraEmpty.removeEmpty(0, trio).removeEmpty(2, trio).add("寺庙", null, trio)
                .keepsEditedVisited(moreDays, Set.of("Y")),
            "actual deletion of two empty days and same-name append retain the visited day");
        check(!extraEmpty.move("Y", 3, trio).removeEmpty(1, trio).removeEmpty(0, trio)
                .add("湖边", null, trio).keepsEditedVisited(moreDays, Set.of("Y")),
            "newly shifted/renamed days cannot inherit the deleted visited day's identity");
        check(blankFirst.beginEdit(route).removeEmpty(0, route)
                .rename(0, "同一天的新标题", LocalDate.of(2030, 1, 2), route)
                .add("新空白日", LocalDate.of(2030, 1, 3), route)
                .keepsEditedVisited(blankFirst, Set.of("A")),
            "issue 365: legitimate rename and shifts do not lose the dated day's original identity");
        check(lakesideTemple.beginEdit(trio).move("X", 1, trio).move("Z", 1, trio)
                .removeEmpty(0, trio).keepsEditedVisited(lakesideTemple, Set.of("Y")),
            "issue 712: removing an actual emptied unvisited day remains valid");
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

        // Issue #164: after saving a day layout, the read-only map page
        // must pick the next stop in schedule order, not original route
        // order. 西湖 -> 灵隐寺 -> 龙井村 with 灵隐寺 moved to day 2
        // leaves day 1 as 西湖 -> 龙井村, so marking 西湖 visited makes
        // 龙井村 next, and only then day 2's 灵隐寺.
        var west = new ItineraryRoute.Stop("west", "西湖", 120.15, 30.25);
        var lingyin = new ItineraryRoute.Stop("lingyin", "灵隐寺", 120.10, 30.24);
        var longjing = new ItineraryRoute.Stop("longjing", "龙井村", 120.10, 30.22);
        var trip = ItineraryRoute.ordered(List.of(west, lingyin, longjing),
            List.of("west", "lingyin", "longjing"));
        var scheduled = ItineraryDays.initial(trip).add("第 2 天", null, trip)
            .move("lingyin", 1, trip);
        check(scheduled.orderedStops(trip).equals(List.of(west, longjing, lingyin)),
            "issue 164: schedule order flattens day 1 then day 2");
        var afterWest = new ItineraryVisitProgress(scheduled.orderedStops(trip), Set.of("west"));
        check(afterWest.visited == 1 && afterWest.next == longjing,
            "issue 164: next stop is day 1's remaining 龙井村, not day 2's 灵隐寺");
        var afterDayOne = new ItineraryVisitProgress(scheduled.orderedStops(trip),
            Set.of("west", "longjing"));
        check(afterDayOne.visited == 2 && afterDayOne.next == lingyin,
            "issue 164: day 2's stop is next only after day 1 is done");
        // No day layout: the original route order still decides.
        var unscheduled = new ItineraryVisitProgress(
            ItineraryDays.initial(trip).orderedStops(trip), Set.of("west"));
        check(unscheduled.next == lingyin,
            "issue 164: unscheduled trip keeps original next stop");
        // Issue #195: the read-only map's road query must offer only
        // same-day adjacent legs. With 灵隐寺 on day 2, day 1's leg is
        // 西湖 -> 龙井村; neither cross-day original leg may be offered,
        // and the single-stop day 2 generates no leg.
        var sameDay = RouteEstimate.segments(trip, scheduled);
        check(sameDay.size() == 1 && sameDay.get(0).from() == west
            && sameDay.get(0).to() == longjing
            && sameDay.get(0).label().equals("1-1. 西湖 → 1-2. 龙井村"),
            "issue 195: only the same-day adjacent leg is offered");
        // Issue #210: the map must accept geometry for exactly the legs
        // the query offers. 西湖 -> 龙井村 are same-day neighbours only
        // after 灵隐寺 moves to day 2; a valid walking result for that
        // leg must reach the canvas, while the cross-day original legs
        // must not.
        var scheduledRoads = new ItineraryRoads();
        scheduledRoads.show(sameDay);
        var sameDayWalk = new RouteEstimate.Result(420, List.of(List.of(
            new RouteEstimate.Point(30.1, 120.1), new RouteEstimate.Point(30.3, 120.3))));
        check(scheduledRoads.receive(sameDay.get(0), RouteEstimate.Mode.WALK, sameDayWalk)
            && scheduledRoads.visible(RouteEstimate.Mode.WALK).equals(List.of(sameDayWalk)),
            "issue 210: same-day leg geometry is drawn, not discarded");
        check(!scheduledRoads.receive(RouteEstimate.segment(trip, 0),
                RouteEstimate.Mode.WALK, sameDayWalk)
            && !scheduledRoads.receive(RouteEstimate.segment(trip, 1),
                RouteEstimate.Mode.WALK, sameDayWalk),
            "issue 210: cross-day original legs never reach the canvas");
        // A saved single-day layout keeps the original adjacent legs.
        var oneDay = RouteEstimate.segments(trip, ItineraryDays.initial(trip));
        check(oneDay.size() == 2 && oneDay.get(0).from() == west
            && oneDay.get(0).to() == lingyin && oneDay.get(1).from() == lingyin
            && oneDay.get(1).to() == longjing,
            "issue 195: single-day layout keeps original legs");
        // No layout at all: plain adjacent legs in route order.
        var plain = RouteEstimate.segments(trip, null);
        check(plain.equals(oneDay), "issue 195: unscheduled trip keeps original legs");
        // Every day single-stop: no leg may bridge two days.
        var eachAlone = scheduled.add("第 3 天", null, trip).move("longjing", 2, trip);
        check(RouteEstimate.segments(trip, eachAlone).isEmpty(),
            "issue 195: single-stop days generate no cross-day leg");
        // Issue #222: the stop timeline shows, under each stop, only its
        // same-day successor leg — the same list the query and map use.
        // With lingyin on day 2 the timeline leg under west is
        // west -> longjing (so its queried 7 minutes land there), and
        // neither cross-day original leg appears under any stop.
        var timeline = RouteEstimate.timelineLegs(sameDay);
        check(timeline.size() == 1 && timeline.get("west") == sameDay.get(0)
            && timeline.get("west").to() == longjing
            && !timeline.containsKey("lingyin") && !timeline.containsKey("longjing"),
            "issue 222: timeline shows same-day successor only, no cross-day leg");
        // Single-day control: original adjacency, unchanged.
        var plainTimeline = RouteEstimate.timelineLegs(plain);
        check(plainTimeline.size() == 2 && plainTimeline.get("west").to() == lingyin
            && plainTimeline.get("lingyin").to() == longjing
            && !plainTimeline.containsKey("longjing"),
            "issue 222: single-day timeline keeps original legs");
        check(RouteEstimate.timelineLegs(List.of()).isEmpty()
            && RouteEstimate.timelineLegs(null).isEmpty(),
            "issue 222: unreadable layout shows no timeline leg");
        // Issue #265: same month/day in different years must not render
        // identically in the picker result or the day title.
        check(ItineraryDays.dateLabel(LocalDate.of(2026, 12, 12)).equals("2026年12月12日"),
            "issue 265: date label keeps the year");
        check(!ItineraryDays.dateLabel(LocalDate.of(2026, 12, 12))
                .equals(ItineraryDays.dateLabel(LocalDate.of(2027, 12, 12))),
            "issue 265: different years differ");
        // Issue #357: the unconfirmed edit-day dialog (name + date)
        // must survive recreation as a draft, without applying it.
        // It round-trips exactly, including a cleared name and a
        // not-yet-chosen date, for both an existing day and a new one.
        var editDraft = new ItineraryDays.DayEditDraft(
            1, "湖边慢行", LocalDate.of(2030, 1, 2));
        var editBack = ItineraryDays.DayEditDraft.decode(editDraft.encode());
        check(editBack != null && editBack.index == 1
            && editBack.name.equals("湖边慢行")
            && LocalDate.of(2030, 1, 2).equals(editBack.date),
            "issue 357: edit draft round-trips name and date");
        var newDayDraft = new ItineraryDays.DayEditDraft(-1, "", null);
        var newDayBack = ItineraryDays.DayEditDraft.decode(newDayDraft.encode());
        check(newDayBack != null && newDayBack.index == -1
            && newDayBack.name.isEmpty() && newDayBack.date == null,
            "issue 357: new-day draft keeps blank name and no date");
        // Corrupt or out-of-range saved drafts restore nothing
        // instead of reopening a bogus editor.
        check(ItineraryDays.DayEditDraft.decode(null) == null
            && ItineraryDays.DayEditDraft.decode("garbage") == null
            && ItineraryDays.DayEditDraft.decode("-2;;0;") == null
            && ItineraryDays.DayEditDraft.decode("0;999999999;1;x") == null,
            "issue 357: corrupt edit draft is dropped");
        rejects(() -> new ItineraryDays.DayEditDraft(
            0, "x".repeat(ItineraryDays.MAX_NAME + 1), null));
        // Issue #356: map pins (and the timeline nodes beside them)
        // must not number stops by the original route once a day
        // layout is saved: with lingyin moved to day 2, day 1 runs
        // west -> longjing, so longjing is day 1's second stop, not
        // "stop 3" behind a next-day stop. Labels say day-within-day.
        var labels = ItineraryDays.stopLabels(trip, scheduled, false);
        check("1-1".equals(labels.get("west"))
            && "1-2".equals(labels.get("longjing"))
            && "2-1".equals(labels.get("lingyin")),
            "issue 356: labels follow the saved day layout, not route order");
        // No layout, or a single day, keeps plain sequential numbers.
        var plainLabels = ItineraryDays.stopLabels(trip, null, false);
        check("1".equals(plainLabels.get("west"))
            && "2".equals(plainLabels.get("lingyin"))
            && "3".equals(plainLabels.get("longjing")),
            "issue 356: unscheduled labels stay sequential");
        var oneDayLabels = ItineraryDays.stopLabels(
            trip, ItineraryDays.initial(trip), false);
        check(oneDayLabels.equals(plainLabels),
            "issue 356: single-day labels stay sequential");
        // A layout that exists but could not be read must not fall
        // back to route-order numbers either: position is unknown.
        // Issue #423: the timeline rows themselves must follow the
        // saved days, not just their numbers. With lingyin on day 2
        // the list runs west, longjing, lingyin; west's same-day leg
        // arrow then points at the row below it (longjing), and no
        // connector joins day 1's last stop to day 2's first.
        check(ItineraryDays.timelineOrder(trip, scheduled)
                .equals(List.of(west, longjing, lingyin)),
            "issue 423: timeline rows group same-day stops together");
        check(ItineraryDays.timelineOrder(trip, null).equals(trip.stops()),
            "issue 423: unscheduled timeline keeps route order");
        check(ItineraryDays.connectorAfter(scheduled, "west", "longjing")
                && !ItineraryDays.connectorAfter(scheduled, "longjing", "lingyin"),
            "issue 423: connector only joins same-day neighbours");
        check(ItineraryDays.connectorAfter(null, "west", "lingyin"),
            "issue 423: unscheduled connector unchanged");
        var unknownLabels = ItineraryDays.stopLabels(trip, null, true);
        check("?".equals(unknownLabels.get("west"))
            && "?".equals(unknownLabels.get("lingyin"))
            && "?".equals(unknownLabels.get("longjing")),
            "issue 356: unreadable layout claims no stop number");
        // Issue #446: the model/form accept 1900-2200, but the system
        // date picker defaults to a 2100 cap, so 2101-2200 could be
        // stored yet never picked. The picker bounds the editor sets
        // must cover exactly the model's range in any time zone.
        check(ItineraryDays.MIN_YEAR == 1900 && ItineraryDays.MAX_YEAR == 2200,
            "issue 446: model year range is the public 1900-2200");
        for (String zone : List.of("UTC", "Asia/Shanghai", "Pacific/Kiritimati",
                "Pacific/Niue", "America/New_York")) {
            ZoneId zoneId = ZoneId.of(zone);
            check(LocalDate.of(1900, 1, 1).equals(Instant.ofEpochMilli(
                    ItineraryDays.pickerMinMillis(zoneId)).atZone(zoneId).toLocalDate()),
                "issue 446: picker min is 1900-01-01 in " + zone);
            check(LocalDate.of(2200, 12, 31).equals(Instant.ofEpochMilli(
                    ItineraryDays.pickerMaxMillis(zoneId)).atZone(zoneId).toLocalDate()),
                "issue 446: picker max is 2200-12-31 in " + zone);
        }
        check(original.rename(0, "第一天", LocalDate.of(2101, 1, 1), route) != null,
            "issue 446: 2101 date is saveable");
        check(original.rename(0, "第一天", LocalDate.of(2200, 12, 31), route) != null,
            "issue 446: 2200-12-31 date is saveable");
        rejects(() -> original.rename(0, "第一天", LocalDate.of(2201, 1, 1), route));
        rejects(() -> original.rename(0, "第一天", LocalDate.of(1899, 12, 31), route));

        System.out.println("PASS_ITINERARY_DAYS " + checks + " assertions");
    }
}
