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

        System.out.println("PASS_TRIP_MAP_PREVIEW " + assertions + " assertions");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
