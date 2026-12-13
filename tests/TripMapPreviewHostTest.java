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
        var drawn = new TripMapPreview(null, List.of(new TripMapPreview.Line("a", "b", true,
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

        // Issue #128: two same-name branches must be distinguishable in the
        // picker by address, while the picked/stored name stays the real POI
        // name. The duplicate-ID row drops out with its address, the unique
        // name keeps a plain label, and a colliding row without an address
        // falls back to the bare name instead of inventing one.
        var labelled = PlaceSelection.options(
            Arrays.asList("沙县小吃", "沙县小吃", "沙县小吃", "西湖", "连锁咖啡", "连锁咖啡"),
            Arrays.asList("poi-a", "poi-a", "poi-b", "poi-c", "poi-d", "poi-e"),
            Arrays.asList("文三路1号", "文三路1号", "教工路2号", "西湖区龙井路", " ", null));
        check(labelled.names().equals(
                List.of("沙县小吃", "沙县小吃", "西湖", "连锁咖啡", "连锁咖啡"))
            && labelled.ids().equals(List.of("poi-a", "poi-b", "poi-c", "poi-d", "poi-e")),
            "issue 128: real names/IDs unchanged by display labels");
        check(labelled.labels().equals(List.of(
                "沙县小吃 · 文三路1号", "沙县小吃 · 教工路2号", "西湖", "连锁咖啡", "连锁咖啡")),
            "issue 128: colliding names carry their address in the picker label");
        check(PlaceSelection.options(List.of("沙县小吃", "沙县小吃"),
                List.of("poi-a", "poi-b"), null).labels()
                .equals(List.of("沙县小吃", "沙县小吃")),
            "issue 128: no addresses supplied, labels stay bare names");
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

        // Issue #123: applying an in-session reorder must hand the map the
        // same edited route. Directed legs that changed lose their old road
        // line at once and are marked for a fresh query (mode kept per leg
        // slot); a surviving directed leg keeps its line. Cancelling the
        // edit never calls publishEdited, so the drawn trip is untouched.
        TripMapPreview.clear();
        var stopA = new ItineraryRoute.Stop("a", "西湖", 120.15, 30.25);
        var stopB = new ItineraryRoute.Stop("b", "龙井村", 120.10, 30.22);
        var stopC = new ItineraryRoute.Stop("c", "灵隐寺", 120.10, 30.24);
        var abc = ItineraryRoute.ordered(List.of(stopA, stopB, stopC), List.of("a", "b", "c"));
        TripMapPreview.publish(draft(abc));
        var originalTrip = TripMapPreview.take();
        TripMapPreview.retain(originalTrip);
        check(ids(originalTrip).equals(List.of("a", "b", "c"))
            && originalTrip.lines().size() == 2 && originalTrip.pendingRoads().isEmpty(),
            "issue 123: original draft drawn in order with both roads");
        check(TripMapPreview.retained() == originalTrip,
            "issue 123: cancelling the edit leaves the drawn trip untouched");

        var swapped = abc.move(0, 1); // 龙井村 -> 西湖 -> 灵隐寺
        check(TripMapPreview.publishEdited(swapped, "rev"), "issue 123: edit published to the map");
        var editedTrip = TripMapPreview.take();
        check(editedTrip != null && ids(editedTrip).equals(List.of("b", "a", "c")),
            "issue 123: map numbering follows the edited order");
        check(TripMapPreview.retained() == editedTrip,
            "issue 123: retained trip replaced so the old order cannot resurrect");
        check(editedTrip.lines().isEmpty(),
            "issue 123: both changed directed legs lose their old-direction lines");
        check(editedTrip.pendingRoads().equals(List.of(
                new TripMapPreview.Leg("b", "a", true, true),
                new TripMapPreview.Leg("a", "c", false, true))),
            "issue 123: changed legs await a fresh road query, mode kept per slot");

        // A fresh road for one changed leg merges in; the other stays
        // pending, and a late result for the old direction is rejected.
        var lineBA = new TripMapPreview.Line("b", "a", true,
            List.of(new TripMapPreview.Point(30.22, 120.10),
                    new TripMapPreview.Point(30.25, 120.15)));
        check(TripMapPreview.publishRoadResult(editedTrip,
                editedTrip.pendingRoads().get(0), List.of(lineBA), 600),
            "issue 123: queried road result accepted");
        var merged = TripMapPreview.take();
        check(merged != null && merged.lines().equals(List.of(lineBA))
            && merged.pendingRoads().equals(List.of(
                new TripMapPreview.Leg("a", "c", false, true)))
            && TripMapPreview.retained() == merged,
            "issue 123: queried road drawn for the new direction only, "
                + "delivered once as the pending trip");
        check(!TripMapPreview.publishRoadResult(editedTrip,
                new TripMapPreview.Leg("a", "b", true, true), List.of(lineBA), 600),
            "issue 123: stale old-direction road result rejected");
        var lineAC = new TripMapPreview.Line("a", "c", false,
            List.of(new TripMapPreview.Point(30.25, 120.15),
                    new TripMapPreview.Point(30.24, 120.10)));
        check(TripMapPreview.publishRoadResult(merged,
                merged.pendingRoads().get(0), List.of(lineAC), 900),
            "issue 123: second queried road result accepted");
        var completed = TripMapPreview.take();
        check(completed != null && completed.pendingRoads().isEmpty()
            && completed.lines().equals(List.of(lineBA, lineAC)),
            "issue 123: second queried road completes the edited trip");

        // Editing again before the fresh roads land keeps a surviving leg
        // pending instead of stranding it with neither line nor query.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped, "rev"), "issue 123: first edit published");
        TripMapPreview.take();
        check(TripMapPreview.publishEdited(swapped.move(2, 0), "rev"),
            "issue 123: second edit before roads land published");
        var reEdited = TripMapPreview.take();
        check(ids(reEdited).equals(List.of("c", "b", "a")) && reEdited.lines().isEmpty()
            && reEdited.pendingRoads().equals(List.of(
                new TripMapPreview.Leg("c", "b", true, true),
                new TripMapPreview.Leg("b", "a", true, true))),
            "issue 123: surviving pending leg stays pending after re-edit");

        // A directed leg that survives the reorder keeps its road; only the
        // new leg is withdrawn and re-queried.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(abc.move(2, 0), "rev"), "issue 123: rotation edit published");
        var rotated = TripMapPreview.take();
        check(ids(rotated).equals(List.of("c", "a", "b"))
            && rotated.lines().size() == 1
            && rotated.lines().get(0).fromId().equals("a")
            && rotated.lines().get(0).toId().equals("b")
            && rotated.pendingRoads().equals(List.of(
                new TripMapPreview.Leg("c", "a", true, true))),
            "issue 123: surviving a->b road kept, new c->a leg re-queried");

        // Same directed IDs but a moved stop coordinate invalidate the road:
        // the geometry no longer ends at the edited stop.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        TripMapPreview.retain(TripMapPreview.take());
        var movedB = abc.replace(1, new ItineraryRoute.Stop("b", "龙井村", 120.11, 30.23));
        check(TripMapPreview.publishEdited(movedB, "rev"), "issue 123: coordinate edit published");
        var movedTrip = TripMapPreview.take();
        check(movedTrip.lines().isEmpty() && movedTrip.pendingRoads().size() == 2,
            "issue 123: coordinate change withdraws both touching roads");

        // An unconfirmed draft (no revision) must not invent a map
        // trip when edited.
        TripMapPreview.clear();
        check(!TripMapPreview.publishEdited(swapped, null)
            && TripMapPreview.take() == null && TripMapPreview.retained() == null,
            "issue 123: unconfirmed edit publishes nothing");

        // Issue #238: a confirmed draft restored from saved state after
        // the process was reclaimed has no in-process preview left, yet
        // applying an edit must still hand the edited order to the map.
        // The old road geometry is gone with the process, so no lines are
        // invented and no leg pretends a mode/duration is known; the
        // stops themselves (the markers) are the restored truth.
        TripMapPreview.clear();
        check(TripMapPreview.publishEdited(swapped, "rev"),
            "issue 238: restored confirmed draft edit published to the map");
        var restoredTrip = TripMapPreview.take();
        check(restoredTrip != null && ids(restoredTrip).equals(List.of("b", "a", "c")),
            "issue 238: map markers follow the edited order after process death");
        check(TripMapPreview.retained() == restoredTrip,
            "issue 238: restored edit becomes the retained trip");
        check(restoredTrip.lines().isEmpty() && restoredTrip.pendingRoads().isEmpty(),
            "issue 238: no fake road lines for geometry lost with the process");
        check(restoredTrip.legs().equals(List.of(
                new TripMapPreview.Leg("b", "a", null, false),
                new TripMapPreview.Leg("a", "c", null, false))),
            "issue 238: legs carry no invented mode or duration");
        // Editing the restored trip again keeps publishing from it.
        check(TripMapPreview.publishEdited(swapped.move(2, 0), "rev")
            && ids(TripMapPreview.take()).equals(List.of("c", "b", "a")),
            "issue 238: second edit of the restored draft still reaches the map");
        // Without a revision, no preview still means no invented map
        // trip (#123 stands).
        TripMapPreview.clear();
        check(!TripMapPreview.publishEdited(swapped, null)
            && TripMapPreview.take() == null && TripMapPreview.retained() == null,
            "issue 238: unconfirmed edit without a preview publishes nothing");

        // Issue #726: the process was reclaimed and the session
        // restored its confirmed draft from saved state, but the
        // in-process preview (pending + retained) died with the
        // process, so the travel map showed no stops at all.
        // Restoring the session republishes the same confirmed
        // stops, stops-only: no fake road lines, no invented
        // mode/duration, and the map can say roads were not
        // restored. No new draft request is involved.
        TripMapPreview.clear();
        check(TripMapPreview.restoreConfirmed(abc, "rev"),
            "issue 726: restored confirmed draft reaches the map");
        var processRestored = TripMapPreview.take();
        check(processRestored != null && ids(processRestored).equals(List.of("a", "b", "c"))
                && TripMapPreview.retained() == processRestored,
            "issue 726: map stops match the restored session draft");
        check(processRestored.stopsOnly() && processRestored.lines().isEmpty()
                && processRestored.pendingRoads().isEmpty()
                && processRestored.legs().equals(List.of(
                    new TripMapPreview.Leg("a", "b", null, false),
                    new TripMapPreview.Leg("b", "c", null, false))),
            "issue 726: restored trip is stops-only, no borrowed roads");
        // Restoring again (rotation in the same process) must not
        // downgrade a preview that still carries its roads.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        var withRoads = TripMapPreview.take();
        TripMapPreview.retain(withRoads);
        check(!TripMapPreview.restoreConfirmed(abc, "rev")
                && TripMapPreview.retained() == withRoads
                && !withRoads.lines().isEmpty() && !withRoads.stopsOnly(),
            "issue 726: same-process restore keeps the drawn roads");
        // Without a revision there is no confirmed draft to restore.
        TripMapPreview.clear();
        check(!TripMapPreview.restoreConfirmed(abc, null)
                && TripMapPreview.take() == null && TripMapPreview.retained() == null,
            "issue 726: unconfirmed draft restores nothing to the map");

        // With the map page foreground, the edit is delivered immediately.
        TripMapPreview.publish(draft(abc));
        List<TripMapPreview> foreground = new ArrayList<>();
        TripMapPreview.Listener foregroundListener = foreground::add;
        TripMapPreview.listen(foregroundListener);
        TripMapPreview.retain(foreground.get(0));
        check(TripMapPreview.publishEdited(swapped, "rev")
            && foreground.size() == 2 && ids(foreground.get(1)).equals(List.of("b", "a", "c"))
            && TripMapPreview.retained() == foreground.get(1),
            "issue 123: foreground map receives the edit at publish time");

        // Issue #147: one queried road result must drive exactly one map
        // update. Delivery is single-channel (publishRoadResult publishes
        // and returns only acceptance), so the foreground listener sees the
        // merged trip once and nothing is left pending for a second redraw.
        check(TripMapPreview.publishRoadResult(foreground.get(1),
                new TripMapPreview.Leg("b", "a", true, true), List.of(lineBA), 600)
            && foreground.size() == 3
            && foreground.get(2).lines().equals(List.of(lineBA))
            && TripMapPreview.take() == null,
            "issue 147: foreground road result delivered exactly once");

        // Leaving the page before the second leg lands: the result stays
        // pending and is consumed exactly once when the page returns.
        TripMapPreview.unlisten(foregroundListener);
        check(TripMapPreview.publishRoadResult(foreground.get(2),
                new TripMapPreview.Leg("a", "c", false, true), List.of(lineAC), 900)
            && foreground.size() == 3,
            "issue 147: road result while away is not delivered to the old page");
        TripMapPreview.listen(foregroundListener);
        check(foreground.size() == 4
            && ids(foreground.get(3)).equals(List.of("b", "a", "c"))
            && foreground.get(3).lines().equals(List.of(lineBA, lineAC))
            && foreground.get(3).pendingRoads().isEmpty()
            && TripMapPreview.take() == null,
            "issue 147: pending road result consumed exactly once on return");
        TripMapPreview.unlisten(foregroundListener);

        // A late result for a superseded edit redraws nothing: the newer
        // edit stays the retained trip and no delivery is queued.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped, "rev"), "issue 147: first edit published");
        var staleEdit = TripMapPreview.take();
        check(TripMapPreview.publishEdited(swapped.move(2, 0), "rev"),
            "issue 147: superseding edit published");
        var currentEdit = TripMapPreview.take();
        check(!TripMapPreview.publishRoadResult(staleEdit,
                new TripMapPreview.Leg("b", "a", true, true), List.of(lineBA), 600)
            && TripMapPreview.take() == null
            && TripMapPreview.retained() == currentEdit,
            "issue 147: late result for superseded edit delivers nothing");
        TripMapPreview.clear();

        // Issue #161: rotating while a changed leg's road query is in
        // flight recreates the map panel, whose per-instance dedupe used
        // to start a second query for the same leg of the same retained
        // draft; the old failure then resolved the leg and the new
        // success was rejected as no longer pending. The claim therefore
        // lives with the retained draft, not with a panel instance: the
        // recreated panel cannot claim the same leg again, so exactly
        // one query settles it.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped, "rev"), "issue 161: edit published");
        var inFlight = TripMapPreview.take();
        var pendingBA = new TripMapPreview.Leg("b", "a", true, true);
        check(TripMapPreview.claimRoadQuery(inFlight, pendingBA),
            "issue 161: first panel claims the pending leg query");
        check(!TripMapPreview.claimRoadQuery(inFlight, pendingBA),
            "issue 161: recreated panel cannot re-query the same leg of the same draft");
        check(TripMapPreview.claimRoadQuery(inFlight,
                new TripMapPreview.Leg("a", "c", false, true)),
            "issue 161: a different pending leg still queries");
        check(TripMapPreview.claimRoadQuery(inFlight,
                new TripMapPreview.Leg("a", "b", true, true)),
            "issue 161: the reverse direction is a different query");
        check(TripMapPreview.claimRoadQuery(inFlight,
                new TripMapPreview.Leg("b", "a", false, true)),
            "issue 161: a different mode is a different query");
        // The single claimed query's success is the result that lands.
        check(TripMapPreview.publishRoadResult(inFlight, pendingBA, List.of(lineBA), 600)
            && TripMapPreview.take().lines().equals(List.of(lineBA)),
            "issue 161: the one claimed query draws its road");
        // The settled leg, made pending again by later edits that
        // reverse it away and back, queries afresh: settling
        // released its claim (#329).
        check(TripMapPreview.publishEdited(abc, "rev"),
            "issue 161: reversing edit published");
        TripMapPreview.take();
        check(TripMapPreview.publishEdited(swapped, "rev"),
            "issue 161: edit back published");
        var nextEdit = TripMapPreview.take();
        check(nextEdit.pendingRoads().contains(pendingBA)
            && TripMapPreview.claimRoadQuery(nextEdit, pendingBA),
            "issue 161: a new edit may query the same directed leg again");
        check(TripMapPreview.publishRoadResult(nextEdit, pendingBA,
                List.of(lineBA), 600),
            "issue 161: the re-queried leg settles");
        TripMapPreview.take();
        TripMapPreview.clear();

        // Issue #148: replacing only the first stop must not strip the
        // session rows of a leg the edit never touched. The map already
        // keeps the surviving directed road (#123); the conversation must
        // keep its confirmed mode/duration label too, while the changed
        // leg gets no old label.
        var west = new ItineraryRoute.Stop("west", "西湖", 120.15, 30.25);
        var lingyin = new ItineraryRoute.Stop("lingyin", "灵隐寺", 120.10, 30.24);
        var longjing = new ItineraryRoute.Stop("longjing", "龙井村", 120.10, 30.22);
        var westRoute = ItineraryRoute.ordered(
            List.of(west, lingyin, longjing), List.of("west", "lingyin", "longjing"));
        var roadWest = new RouteEstimate.Result(600, List.of(List.of(
            new RouteEstimate.Point(30.25, 120.15), new RouteEstimate.Point(30.24, 120.10))));
        var roadTaxi = new RouteEstimate.Result(420, List.of(List.of(
            new RouteEstimate.Point(30.24, 120.10), new RouteEstimate.Point(30.22, 120.10))));
        var taxiDraft = new PlanTripClient.Draft("rev", westRoute, List.of("", "", ""),
            List.of(new PlanTripClient.Leg("walk", "ready", roadWest),
                    new PlanTripClient.Leg("taxi", "ready", roadTaxi)),
            List.of());
        var garden = new ItineraryRoute.Stop("garden", "杭州植物园", 120.12, 30.26);
        var replacedFirst = westRoute.replace(0, garden);
        var afterReplace = PlanRow.afterEdit(westRoute, taxiDraft.rows(), replacedFirst);
        check(afterReplace.equals(List.of(
                PlanRow.stop("杭州植物园"),
                PlanRow.stop("灵隐寺"),
                PlanRow.transport("建议打车 · 高德约 7 分钟"),
                PlanRow.stop("龙井村"))),
            "issue 148: unchanged lingyin->longjing taxi label survives replacing the first stop, got "
                + afterReplace);

        // Editing again, replacing the first stop once more, still keeps the
        // untouched leg; replacing the last stop then withdraws it, because
        // that leg itself changed.
        var anotherFirst = replacedFirst.replace(0,
            new ItineraryRoute.Stop("museum", "浙江省博物馆", 120.13, 30.25));
        var afterSecond = PlanRow.afterEdit(replacedFirst, afterReplace, anotherFirst);
        check(afterSecond.contains(PlanRow.transport("建议打车 · 高德约 7 分钟"))
                && afterSecond.size() == 4,
            "issue 148: surviving label is carried through a second unrelated edit");
        var replacedLast = anotherFirst.replace(2,
            new ItineraryRoute.Stop("tea", "中国茶叶博物馆", 120.11, 30.23));
        check(PlanRow.afterEdit(anotherFirst, afterSecond, replacedLast).equals(List.of(
                PlanRow.stop("浙江省博物馆"), PlanRow.stop("灵隐寺"),
                PlanRow.stop("中国茶叶博物馆"))),
            "issue 148: replacing an endpoint withdraws that leg's old label");

        // A surviving directed leg keeps its label in its new slot (rotation),
        // matching the map; reversed or coordinate-moved legs keep nothing.
        var abcRows = draft(abc).rows();
        check(PlanRow.afterEdit(abc, abcRows, abc.move(2, 0)).equals(List.of(
                PlanRow.stop("灵隐寺"), PlanRow.stop("西湖"),
                PlanRow.transport("建议步行 · 高德约 10 分钟"), PlanRow.stop("龙井村"))),
            "issue 148: surviving a->b label follows the leg to its new slot");
        check(PlanRow.afterEdit(abc, abcRows, swapped).stream()
                .noneMatch(row -> row.kind() == PlanRow.Kind.TRANSPORT),
            "issue 148: reversed legs inherit no old label");
        check(PlanRow.afterEdit(abc, abcRows, movedB).stream()
                .noneMatch(row -> row.kind() == PlanRow.Kind.TRANSPORT),
            "issue 148: a moved coordinate withdraws both touching labels");

        // An unchanged leg whose road was never queried keeps that honest
        // state instead of silently losing the mode (#123, #330).
        var pendingDraft = new PlanTripClient.Draft("rev", westRoute, List.of("", "", ""),
            List.of(new PlanTripClient.Leg("walk", "ready", roadWest),
                    new PlanTripClient.Leg("taxi", "pending", null)),
            List.of());
        check(PlanRow.afterEdit(westRoute, pendingDraft.rows(), replacedFirst)
                .contains(PlanRow.transport("建议打车 · 路线未查询")),
            "issue 148: unchanged unqueried leg keeps its mode and state");

        // Issue #330: a delivered draft whose optional road lookup never
        // ran has no queued query (pendingRoads is empty for original
        // legs), so its rows must not promise 路线待查询 forever; the leg
        // is honestly unqueried. Only an edit-changed leg with a fresh
        // query in flight (#162 below) may say 待查询.
        check(pendingDraft.rows().contains(PlanRow.transport("建议打车 · 路线未查询"))
                && pendingDraft.rows().stream().noneMatch(
                    row -> row.text().contains("路线待查询")),
            "issue 330: delivered unqueried leg is not labelled pending");

        foregroundRoadSnapshot(taxiDraft, replacedFirst, afterReplace);

        // Issue #162: the changed leg's fresh road result must reach the
        // session rows, not only the map geometry. While it is pending the
        // session says so; once the query lands, the leg shows the mode it
        // was queried in and the real duration; a failed query says no
        // road was found instead of inventing a time. The untouched leg
        // keeps its label throughout, and a stale draft syncs nothing.
        TripMapPreview.clear();
        TripMapPreview.publish(taxiDraft);
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(replacedFirst, "rev"), "issue 162: edit published");
        var editedPreview = TripMapPreview.take();
        check(PlanRow.withRoadResults(replacedFirst, afterReplace, editedPreview, "rev", PlanRow.RoadQuery.QUEUED).equals(List.of(
                PlanRow.stop("杭州植物园"),
                PlanRow.transport("建议步行 · 路线待查询"),
                PlanRow.stop("灵隐寺"),
                PlanRow.transport("建议打车 · 高德约 7 分钟"),
                PlanRow.stop("龙井村"))),
            "issue 162: pending new leg is labelled pending, untouched leg kept");
        // Issue #727: the same pending leg must not promise 路线待查询
        // when no local query can be submitted. Without a configured
        // key it says so; with a key but no consent it names the
        // recoverable state. The edited stops stay either way.
        check(PlanRow.withRoadResults(replacedFirst, afterReplace, editedPreview, "rev",
                PlanRow.RoadQuery.UNCONFIGURED).equals(List.of(
                PlanRow.stop("杭州植物园"),
                PlanRow.transport("建议步行 · 本机未配置，不能查路"),
                PlanRow.stop("灵隐寺"),
                PlanRow.transport("建议打车 · 高德约 7 分钟"),
                PlanRow.stop("龙井村"))),
            "issue 727: unconfigured build does not promise a pending query");
        check(PlanRow.withRoadResults(replacedFirst, afterReplace, editedPreview, "rev",
                PlanRow.RoadQuery.AWAITING_CONSENT)
                .contains(PlanRow.transport("建议步行 · 同意高德地图后可查路线")),
            "issue 727: consent-recoverable pending leg says so");
        var lineGarden = new TripMapPreview.Line("garden", "lingyin", true,
            List.of(new TripMapPreview.Point(30.26, 120.12),
                    new TripMapPreview.Point(30.24, 120.10)));
        check(TripMapPreview.publishRoadResult(editedPreview,
                editedPreview.pendingRoads().get(0), List.of(lineGarden), 420),
            "issue 162: queried road with duration accepted");
        TripMapPreview.take();
        check(PlanRow.withRoadResults(replacedFirst, afterReplace, TripMapPreview.retained(), "rev", PlanRow.RoadQuery.QUEUED)
                .equals(List.of(
                    PlanRow.stop("杭州植物园"),
                    PlanRow.transport("建议步行 · 高德约 7 分钟"),
                    PlanRow.stop("灵隐寺"),
                    PlanRow.transport("建议打车 · 高德约 7 分钟"),
                    PlanRow.stop("龙井村"))),
            "issue 162: session rows gain the new leg mode and real duration");
        check(PlanRow.withRoadResults(westRoute, taxiDraft.rows(),
                TripMapPreview.retained(), "rev", PlanRow.RoadQuery.QUEUED) == null,
            "issue 162: a stale draft's rows are not synced from the edited preview");

        // Same edit, query finds no road: explicit unavailable, no time.
        TripMapPreview.clear();
        TripMapPreview.publish(taxiDraft);
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(replacedFirst, "rev"), "issue 162: edit republished");
        var failedPreview = TripMapPreview.take();
        check(TripMapPreview.publishRoadResult(failedPreview,
                failedPreview.pendingRoads().get(0), List.of(), 0),
            "issue 162: unavailable road result accepted");
        TripMapPreview.take();
        check(PlanRow.withRoadResults(replacedFirst, afterReplace, TripMapPreview.retained(), "rev", PlanRow.RoadQuery.QUEUED)
                .contains(PlanRow.transport("建议步行 · 暂无高德路线")),
            "issue 162: failed query is labelled unavailable without a fabricated duration");
        // Issue #227: provider confirms a duration but returns no
        // geometry. The session must keep the 7 minutes; the map simply
        // has no line to draw (never a fabricated road).
        TripMapPreview.clear();
        TripMapPreview.publish(taxiDraft);
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(replacedFirst, "rev"), "issue 227: edit republished");
        var noGeometryPreview = TripMapPreview.take();
        check(TripMapPreview.publishRoadResult(noGeometryPreview,
                noGeometryPreview.pendingRoads().get(0), List.of(), 420),
            "issue 227: duration without geometry accepted");
        TripMapPreview.take();
        check(PlanRow.withRoadResults(replacedFirst, afterReplace, TripMapPreview.retained(), "rev", PlanRow.RoadQuery.QUEUED)
                .contains(PlanRow.transport("建议步行 · 高德约 7 分钟")),
            "issue 227: confirmed duration shown despite empty geometry");
        check(TripMapPreview.retained().lines().stream()
                .noneMatch(line -> line.fromId().equals("garden")),
            "issue 227: no geometry means no drawn line for the leg");
        TripMapPreview.clear();

        // #783: the edited walk was waiting on a query or consent.
        // The other leg already had a confirmed taxi duration.
        for (var query : PlanRow.RoadQuery.values()) {
            TripMapPreview.retain(editedPreview);
            var live = PlanRow.withRoadResults(replacedFirst, afterReplace, editedPreview, "rev", query);
            var savedRows = live.stream().map(PlanRow::encode).map(PlanRow::decode).toList();
            var savedRoute = ItineraryRoute.parse(replacedFirst.toJson());
            check(!TripMapPreview.restoreConfirmed(savedRoute, "rev")
                    && PlanRow.withRoadResults(savedRoute, savedRows, TripMapPreview.retained(),
                        "rev", query).equals(live),
                "issue 783: rotation preserves the actual query state " + query);

            TripMapPreview.clear();
            check(TripMapPreview.restoreConfirmed(savedRoute, "rev")
                    && TripMapPreview.retained().pendingRoads().isEmpty(),
                "issue 783: process recovery cannot resume the old query");
            var recovered = PlanRow.withRoadResults(savedRoute, savedRows,
                TripMapPreview.retained(), "rev", query);
            var expected = new ArrayList<>(live);
            if (query != PlanRow.RoadQuery.UNCONFIGURED)
                expected.set(1, PlanRow.transport("建议步行 · 道路未恢复"));
            check(recovered.equals(expected)
                    && recovered.contains(PlanRow.transport("建议打车 · 高德约 7 分钟")),
                "issue 783: only stale promises change after process death " + query);
            TripMapPreview.clear();
        }

        // Issue #422: two drafts over the very same stops/coords are
        // still different plans. Session A walked (~5 min); draft B,
        // shown on the map meanwhile, taxis (~14 min). Restoring A
        // without any edit must not rewrite A's labels from B's
        // retained preview: only the same draft revision may sync.
        var walkRowsA = List.of(
            PlanRow.stop("西湖"), PlanRow.transport("建议步行 · 高德约 5 分钟"),
            PlanRow.stop("灵隐寺"), PlanRow.transport("建议步行 · 高德约 5 分钟"),
            PlanRow.stop("龙井村"));
        var previewB = new TripMapPreview(westRoute, List.of(), List.of(
            new TripMapPreview.Leg("west", "lingyin", false, false, 840),
            new TripMapPreview.Leg("lingyin", "longjing", false, false, 840)), "rev-b");
        check(PlanRow.withRoadResults(westRoute, walkRowsA, previewB, "rev-a", PlanRow.RoadQuery.QUEUED) == null,
            "issue 422: another draft revision over identical stops syncs nothing");
        check(PlanRow.withRoadResults(westRoute, walkRowsA, previewB, null, PlanRow.RoadQuery.QUEUED) == null,
            "issue 422: an unconfirmed session revision syncs nothing");
        var syncedB = PlanRow.withRoadResults(westRoute, walkRowsA, previewB, "rev-b", PlanRow.RoadQuery.QUEUED);
        check(syncedB != null && syncedB.contains(
                PlanRow.transport("建议打车 · 高德约 14 分钟")),
            "issue 422: the same draft revision still syncs its road labels");

        // Rows that do not align with the pre-edit route (or are absent) are
        // never trusted to attribute a label to a leg: names only.
        var misaligned = List.of(PlanRow.stop("别处"), PlanRow.transport("建议打车 · 高德约 7 分钟"),
            PlanRow.stop("灵隐寺"), PlanRow.stop("龙井村"));
        check(PlanRow.afterEdit(westRoute, misaligned, replacedFirst).stream()
                .noneMatch(row -> row.kind() == PlanRow.Kind.TRANSPORT),
            "issue 148: misaligned rows attribute no label");
        check(PlanRow.afterEdit(null, null, replacedFirst).equals(List.of(
                PlanRow.stop("杭州植物园"), PlanRow.stop("灵隐寺"), PlanRow.stop("龙井村"))),
            "issue 148: no pre-edit rows means stop names only");

        // Issue #199: starting a new plan clear()s the retained trip, but a
        // reused map panel still holds (and draws) the old one. On resume
        // the panel asks whether what it shows was superseded: only a shown
        // trip whose retained copy is gone counts. A plain tab switch (no
        // clear) keeps the current trip, and a panel showing nothing has
        // nothing to remove.
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc));
        var shownTrip = TripMapPreview.take();
        TripMapPreview.retain(shownTrip);
        check(!TripMapPreview.superseded(shownTrip),
            "issue 199: tab switch without a new plan keeps the current trip");
        check(!TripMapPreview.superseded(null),
            "issue 199: a panel showing no trip has nothing superseded");
        TripMapPreview.clear();
        check(TripMapPreview.superseded(shownTrip),
            "issue 199: new plan clear() supersedes the trip the panel still shows");
        // The new plan's draft, once drawn and retained, is current again.
        TripMapPreview.publish(draft(abc));
        var newTrip = TripMapPreview.take();
        TripMapPreview.retain(newTrip);
        check(!TripMapPreview.superseded(newTrip),
            "issue 199: the new draft is not superseded once retained");
        TripMapPreview.clear();

        // Issue #328: an old session's edit is bound to the draft that
        // produced it (its revision). When another draft has since
        // become the current map trip, applying the old edit must not
        // use that draft as its baseline or inherit its modes -- even
        // when both drafts happen to visit the same stops. The edit
        // switches the map to the old draft's own state: its stops,
        // no invented lines/modes/durations.
        TripMapPreview.clear();
        var draftA = new PlanTripClient.Draft("rev-a", abc, List.of("", "", ""),
            List.of(new PlanTripClient.Leg("walk", "ready", roadABFor328()),
                    new PlanTripClient.Leg("taxi", "ready", roadBCFor328())),
            List.of());
        var draftB = new PlanTripClient.Draft("rev-b", abc, List.of("", "", ""),
            List.of(new PlanTripClient.Leg("taxi", "ready", roadABFor328()),
                    new PlanTripClient.Leg("taxi", "ready", roadBCFor328())),
            List.of());
        checkPublicationOwner(draftA, draftB, swapped);
        TripMapPreview.publish(draftA);
        TripMapPreview.retain(TripMapPreview.take());
        TripMapPreview.publish(draftB);
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped, "rev-a"),
            "issue 328: old session edit still publishes its own draft");
        var switched = TripMapPreview.take();
        check(switched != null && ids(switched).equals(List.of("b", "a", "c")),
            "issue 328: map switches to the edited old draft's stops");
        check(switched.lines().isEmpty() && switched.pendingRoads().isEmpty()
            && switched.legs().equals(List.of(
                new TripMapPreview.Leg("b", "a", null, false),
                new TripMapPreview.Leg("a", "c", null, false))),
            "issue 328: no mode, line or duration inherited from the other draft");
        check(TripMapPreview.retained() == switched,
            "issue 328: switched draft becomes the retained trip");
        // Editing the switched draft again stays bound to rev-a.
        check(TripMapPreview.publishEdited(swapped.move(2, 0), "rev-a")
            && ids(TripMapPreview.take()).equals(List.of("c", "b", "a")),
            "issue 328: second edit of the old draft still publishes");
        // Same-source edit still inherits its own draft's slot modes.
        TripMapPreview.clear();
        TripMapPreview.publish(draftA);
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped, "rev-a"),
            "issue 328: same-source edit published");
        check(TripMapPreview.take().pendingRoads().equals(List.of(
                new TripMapPreview.Leg("b", "a", true, true),
                new TripMapPreview.Leg("a", "c", false, true))),
            "issue 328: same-source edit keeps its own walk/taxi slot modes");
        // No revision (unconfirmed draft) publishes nothing, even
        // with a current trip present.
        check(!TripMapPreview.publishEdited(swapped, null),
            "issue 328: edit without a draft revision publishes nothing");
        TripMapPreview.clear();

        // Issue #329: a second edit that leaves a pending leg
        // untouched must not re-query it. The in-flight query keeps
        // its claim across the edit, and its success still lands on
        // the newer route; only genuinely changed legs query anew.
        TripMapPreview.clear();
        var abc329 = abc.move(0, 1).move(1, 0);
        var swapped329 = abc329.move(0, 1);
        TripMapPreview.publish(draft(abc329));
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped329, "rev"),
            "issue 329: first edit published");
        var firstEdit329 = TripMapPreview.take();
        var pendingBA329 = new TripMapPreview.Leg("b", "a", true, true);
        check(TripMapPreview.claimRoadQuery(firstEdit329, pendingBA329),
            "issue 329: first edit claims the b->a query");
        var stopD329 = new ItineraryRoute.Stop("d", "断桥", 120.15, 30.26);
        check(TripMapPreview.publishEdited(swapped329.replace(2, stopD329), "rev"),
            "issue 329: second edit changes only the third stop");
        var secondEdit329 = TripMapPreview.take();
        check(ids(secondEdit329).equals(List.of("b", "a", "d"))
            && secondEdit329.pendingRoads().contains(pendingBA329),
            "issue 329: unchanged b->a leg stays pending after second edit");
        check(!TripMapPreview.claimRoadQuery(secondEdit329, pendingBA329),
            "issue 329: unchanged leg is not queried a second time");
        check(TripMapPreview.publishRoadResult(firstEdit329, pendingBA329,
                List.of(lineBA), 600),
            "issue 329: in-flight success lands on the newer route");
        var landed329 = TripMapPreview.take();
        check(landed329 != null && landed329.lines().equals(List.of(lineBA))
            && landed329.pendingRoads().equals(List.of(
                new TripMapPreview.Leg("a", "d", false, true))),
            "issue 329: b->a resolved, only the changed a->d leg still pending");
        // The changed leg queries and settles on its own.
        var pendingAD329 = new TripMapPreview.Leg("a", "d", false, true);
        check(TripMapPreview.claimRoadQuery(landed329, pendingAD329),
            "issue 329: changed leg claims its own query");
        check(TripMapPreview.publishRoadResult(landed329, pendingAD329,
                List.of(), 0)
            && TripMapPreview.take().pendingRoads().isEmpty(),
            "issue 329: changed leg failure settles only itself");
        // Once settled, a later edit that makes b->a pending again
        // may query it afresh (the claim was released on settle).
        check(TripMapPreview.publishEdited(
                swapped329.replace(2, stopD329).move(1, 0), "rev"),
            "issue 329: edit away published");
        TripMapPreview.take();
        check(TripMapPreview.publishEdited(swapped329.replace(2, stopD329), "rev"),
            "issue 329: edit back published");
        var rePending329 = TripMapPreview.take();
        check(rePending329.pendingRoads().contains(pendingBA329)
            && TripMapPreview.claimRoadQuery(rePending329, pendingBA329),
            "issue 329: settled leg re-pended by a later edit queries again");
        check(TripMapPreview.publishRoadResult(rePending329, pendingBA329,
                List.of(lineBA), 600),
            "issue 329: re-queried leg settles");
        TripMapPreview.take();
        // A different draft's identical leg is a different query: its
        // claim is independent, and the other draft's result cannot
        // settle this draft's leg.
        TripMapPreview.clear();
        var draftB329 = new PlanTripClient.Draft("rev-b329", abc329,
            List.of("", "", ""),
            List.of(new PlanTripClient.Leg("walk", "ready", roadABFor328()),
                    new PlanTripClient.Leg("taxi", "ready", roadBCFor328())),
            List.of());
        TripMapPreview.publish(draftB329);
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped329, "rev-b329"),
            "issue 329: other draft edit published");
        var otherEdit329 = TripMapPreview.take();
        check(TripMapPreview.claimRoadQuery(otherEdit329, pendingBA329),
            "issue 329: other draft claims its own b->a query");
        TripMapPreview.clear();
        TripMapPreview.publish(draft(abc329));
        TripMapPreview.retain(TripMapPreview.take());
        check(TripMapPreview.publishEdited(swapped329.move(0, 1).move(1, 0), "rev"),
            "issue 329: current draft edit published");
        var currentEdit329 = TripMapPreview.take();
        check(TripMapPreview.claimRoadQuery(currentEdit329, pendingBA329),
            "issue 329: current draft claim independent of other draft");
        check(!TripMapPreview.publishRoadResult(otherEdit329, pendingBA329,
                List.of(lineBA), 600),
            "issue 329: other draft result cannot settle current leg");
        check(TripMapPreview.publishRoadResult(currentEdit329, pendingBA329,
                List.of(lineBA), 600),
            "issue 329: current draft result settles its leg");
        TripMapPreview.take();
        TripMapPreview.clear();

        // Issue #441: a pending leg removed by one edit and re-added by
        // the next is a new query, not the old one. The first a->b
        // query is still in flight when a->c->b deletes the leg; when
        // a->b->c brings it back (same endpoints, same mode) it must
        // claim afresh, and the old query's timeout must not settle
        // the re-added leg. A leg that survives every edit keeps its
        // single claim (#329 above).
        var bac441 = ItineraryRoute.ordered(List.of(stopB, stopA, stopC),
            List.of("b", "a", "c"));
        var draft441 = new PlanTripClient.Draft("rev-441", bac441,
            List.of("", "", ""),
            List.of(new PlanTripClient.Leg("walk", "ready", roadABFor328()),
                    new PlanTripClient.Leg("taxi", "ready", roadBCFor328())),
            List.of());
        TripMapPreview.publish(draft441);
        TripMapPreview.retain(TripMapPreview.take());
        var abc441 = bac441.move(0, 1);
        check(TripMapPreview.publishEdited(abc441, "rev-441"),
            "issue 441: edit to a->b->c published");
        var first441 = TripMapPreview.take();
        var pendingAB441 = new TripMapPreview.Leg("a", "b", true, true);
        check(first441.pendingRoads().contains(pendingAB441)
            && TripMapPreview.claimRoadQuery(first441, pendingAB441),
            "issue 441: first a->b query claimed");
        check(!TripMapPreview.claimRoadQuery(first441, pendingAB441),
            "issue 441: same leg not queried twice while it survives");
        var acb441 = abc441.move(1, 2);
        check(TripMapPreview.publishEdited(acb441, "rev-441"),
            "issue 441: edit to a->c->b removes a->b");
        var removed441 = TripMapPreview.take();
        check(ids(removed441).equals(List.of("a", "c", "b"))
            && !removed441.pendingRoads().contains(pendingAB441),
            "issue 441: a->b gone in the middle edit");
        var abc441Again = acb441.move(2, 1);
        check(TripMapPreview.publishEdited(abc441Again, "rev-441"),
            "issue 441: edit back to a->b->c published");
        var reAdded441 = TripMapPreview.take();
        check(reAdded441.pendingRoads().contains(pendingAB441)
            && TripMapPreview.claimRoadQuery(reAdded441, pendingAB441),
            "issue 441: re-added a->b claims a fresh query");
        check(!TripMapPreview.publishRoadResult(first441, pendingAB441,
                List.of(), 0)
            && TripMapPreview.take() == null
            && TripMapPreview.retained() == reAdded441
            && reAdded441.pendingRoads().contains(pendingAB441),
            "issue 441: old timeout cannot settle the re-added leg");
        var lineAB441 = new TripMapPreview.Line("a", "b", true,
            List.of(new TripMapPreview.Point(30.25, 120.15),
                    new TripMapPreview.Point(30.22, 120.10)));
        check(TripMapPreview.publishRoadResult(reAdded441, pendingAB441,
                List.of(lineAB441), 600),
            "issue 441: fresh query settles the re-added leg");
        var settled441 = TripMapPreview.take();
        check(settled441 != null && settled441.lines().equals(List.of(lineAB441))
            && !settled441.pendingRoads().contains(pendingAB441),
            "issue 441: re-added leg drawn from its own query");
        TripMapPreview.clear();

        System.out.println("PASS_TRIP_MAP_PREVIEW " + assertions + " assertions");
    }

    // #795: the user returned to the conversation BEFORE the edited
    // leg finished. No second resume is needed to see or save its duration.
    private static void foregroundRoadSnapshot(PlanTripClient.Draft draft,
            ItineraryRoute edit, List<PlanRow> editedRows) {
        TripMapPreview.clear();
        TripMapPreview.publish(draft);
        TripMapPreview.retain(TripMapPreview.take());
        TripMapPreview.publishEdited(edit, draft.revision());
        var trip = TripMapPreview.take();
        var leg = trip.pendingRoads().get(0);
        var snapshots = new ArrayList<String>();
        Runnable refresh = () -> snapshots.add(PlanRow.historyText(PlanRow.withRoadResults(
            edit, editedRows, TripMapPreview.retained(), draft.revision(), PlanRow.RoadQuery.QUEUED)));
        refresh.run();
        check(snapshots.get(0).contains("保存时未获得用时"), "issue 795: still pending at save");
        TripMapPreview.observeRoadResults(refresh);
        try {
            var stale = new TripMapPreview(edit, trip.lines(), trip.legs(), "another-revision");
            check(!TripMapPreview.publishRoadResult(stale, leg, List.of(), 900)
                    && snapshots.size() == 1, "issue 795: reject same route from another draft");
            check(TripMapPreview.publishRoadResult(trip, leg, List.of(), 660)
                    && snapshots.size() == 2 && snapshots.get(1).contains("建议步行 · 高德约 11 分钟")
                    && snapshots.get(1).contains("建议打车 · 高德约 7 分钟")
                    && !snapshots.get(1).contains("保存时未获得用时"),
                "issue 795: save includes the accepted duration before returning to the map");
            check(TripMapPreview.take() == TripMapPreview.retained() && TripMapPreview.take() == null,
                "issue 795: the map still gets its handoff exactly once");
        } finally {
            TripMapPreview.unobserveRoadResults(refresh);
        }
        TripMapPreview.retain(trip);
        check(TripMapPreview.publishRoadResult(trip, leg, List.of(), 0) && snapshots.size() == 2,
            "issue 795: paused conversation receives no notifications");
        TripMapPreview.clear();
    }

    private static PlanTripClient.Draft draft(ItineraryRoute route) {
        var roadAB = new RouteEstimate.Result(600, List.of(List.of(
            new RouteEstimate.Point(30.25, 120.15), new RouteEstimate.Point(30.22, 120.10))));
        var roadBC = new RouteEstimate.Result(900, List.of(List.of(
            new RouteEstimate.Point(30.22, 120.10), new RouteEstimate.Point(30.24, 120.10))));
        return new PlanTripClient.Draft("rev", route, List.of("", "", ""),
            List.of(new PlanTripClient.Leg("walk", "ready", roadAB),
                    new PlanTripClient.Leg("taxi", "ready", roadBC)),
            List.of());
    }

    private static RouteEstimate.Result roadABFor328() {
        return new RouteEstimate.Result(600, List.of(List.of(
            new RouteEstimate.Point(30.25, 120.15),
            new RouteEstimate.Point(30.22, 120.10))));
    }

    private static RouteEstimate.Result roadBCFor328() {
        return new RouteEstimate.Result(900, List.of(List.of(
            new RouteEstimate.Point(30.22, 120.10),
            new RouteEstimate.Point(30.24, 120.10))));
    }

    private static void checkPublicationOwner(PlanTripClient.Draft a,
            PlanTripClient.Draft b, ItineraryRoute edit) {
        // #796: a late receipt and an old chat restored by rotation are
        // both passive. Neither may replace B, even before B has roads.
        String old = TripMapPreview.claim(null);
        String current = TripMapPreview.claim(null);
        check(!TripMapPreview.restoreConfirmed(a.route(), a.revision())
                && !TripMapPreview.tryPublish(old, a)
                && TripMapPreview.take() == null && TripMapPreview.retained() == null,
            "issue 796: B owns the empty map while waiting");
        check(TripMapPreview.tryPublish(new String(current), b),
            "issue 796: B can finish using its restored ticket");
        check(!TripMapPreview.restoreConfirmed(a.route(), a.revision())
                && !TripMapPreview.tryPublish(old, a),
            "issue 796: A cannot overwrite the waiting handoff");
        List<TripMapPreview> frames = new ArrayList<>();
        TripMapPreview.Listener listener = trip -> {
            frames.add(trip);
            TripMapPreview.retain(trip);
        };
        TripMapPreview.listen(listener);
        var shown = TripMapPreview.retained();
        check(shown != null && shown.draftRevision().equals(b.revision())
                && shown.lines().size() == 2 && frames.size() == 1,
            "issue 796: B reaches the map with both roads");
        check(!TripMapPreview.restoreConfirmed(b.route(), b.revision())
                && !TripMapPreview.restoreConfirmed(a.route(), a.revision())
                && !TripMapPreview.tryPublish(old, a)
                && frames.size() == 1 && TripMapPreview.retained() == shown,
            "issue 796: rotating either chat and completing A do not redraw B");
        // An explicit change can take over, unlike a passive restoration.
        TripMapPreview.claim(current);
        check(TripMapPreview.publishEdited(edit, b.revision())
                && !TripMapPreview.retained().pendingRoads().isEmpty(),
            "issue 796: the owning editor keeps its route modes");
        String waiting = TripMapPreview.claim(null);
        TripMapPreview.claim(old);
        check(TripMapPreview.publishEdited(edit, a.revision())
                && TripMapPreview.retained().stopsOnly()
                && !TripMapPreview.tryPublish(waiting, b),
            "issue 796: applying A takes ownership without borrowing B's roads");
        TripMapPreview.unlisten(listener);
        TripMapPreview.clear();
        check(TripMapPreview.restoreConfirmed(a.route(), a.revision())
                && !TripMapPreview.restoreConfirmed(b.route(), b.revision())
                && TripMapPreview.take().draftRevision().equals(a.revision()),
            "issue 796: only the first confirmed restoration seeds a fresh process");
        TripMapPreview.clear();
    }

    private static List<String> ids(TripMapPreview trip) {
        return trip.route().stops().stream().map(stop -> stop.id).toList();
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
