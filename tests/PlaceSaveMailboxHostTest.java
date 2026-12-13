package com.example.travelguide.places;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #497: 「保存标记点」 was tapped in an Amap place
 * detail, the detail was closed (or the page rotated) while the
 * write was still queued, and a storage failure then vanished --
 * no mark in the list and no word that the save had failed, even
 * though closing the detail never cancelled the accepted save.
 * The outcome must reach the list/restored page exactly once,
 * carrying the place so failure can offer a retry, and another
 * account's page must not consume it.
 */
public final class PlaceSaveMailboxHostTest {
    private static int cases;

    public static void main(String[] args) {
        PlaceSaveMailbox<String> mailbox = new PlaceSaveMailbox<>();

        // Save accepted, detail closed, page gone before it settles:
        // the failure is held, with the place payload for retry.
        mailbox.begin("acct-a");
        check(mailbox.inFlight("acct-a"), "accepted save is in flight");
        check(!mailbox.inFlight("acct-b"), "other account has none");
        mailbox.publish(new PlaceSaveMailbox.Outcome<>(
            "acct-a", "place-1", "西湖", false, false));
        check(!mailbox.inFlight("acct-a"), "settled save clears in flight");
        cases++;

        // Another account's page must not consume it.
        List<String> seen = new ArrayList<>();
        mailbox.attach(outcome -> {
            if (!"acct-b".equals(outcome.account)) return false;
            seen.add(outcome.placeName);
            return true;
        });
        check(seen.isEmpty(), "other account does not take the outcome");
        cases++;

        // The same account's list page receives it exactly once.
        mailbox.attach(outcome -> {
            if (!"acct-a".equals(outcome.account)) return false;
            seen.add(outcome.payload + ":" + outcome.placeName
                + ":" + outcome.success);
            return true;
        });
        check(seen.equals(List.of("place-1:西湖:false")),
            "list page sees the failure with its place, got " + seen);
        seen.clear();
        mailbox.attach(outcome -> { seen.add(outcome.placeName); return true; });
        check(seen.isEmpty(), "outcome delivered exactly once");
        cases++;

        // Outcome arriving while the list page is attached (detail
        // closed, page alive) is delivered live, not held.
        mailbox.begin("acct-a");
        mailbox.publish(new PlaceSaveMailbox.Outcome<>(
            "acct-a", "place-2", "灵隐寺", true, true));
        check(seen.equals(List.of("灵隐寺")),
            "attached page receives the outcome live");
        seen.clear();
        cases++;

        // Two queued saves settling while no page is attached are
        // both held and delivered in order, neither overwriting.
        PlaceSaveMailbox<String> queued = new PlaceSaveMailbox<>();
        queued.begin("acct-a");
        queued.begin("acct-a");
        queued.publish(new PlaceSaveMailbox.Outcome<>(
            "acct-a", "p1", "甲", false, false));
        queued.publish(new PlaceSaveMailbox.Outcome<>(
            "acct-a", "p2", "乙", true, false));
        check(!queued.inFlight("acct-a"), "both queued saves settled");
        queued.attach(outcome -> { seen.add(outcome.placeName); return true; });
        check(seen.equals(List.of("甲", "乙")),
            "queued outcomes delivered in order, got " + seen);
        cases++;

        // Detail stayed open and handled the result itself: settle
        // clears in flight and holds nothing for the list page.
        seen.clear();
        queued.begin("acct-a");
        queued.settle("acct-a");
        check(!queued.inFlight("acct-a"), "self-settled save clears");
        queued.attach(outcome -> { seen.add(outcome.placeName); return true; });
        check(seen.isEmpty(), "self-settled save holds no outcome");
        cases++;

        // Issue #696: the in-flight save is tracked per place, so a
        // detail restored by rotation for that place can show
        // saving while other places stay saveable, and settling
        // clears only that place.
        PlaceSaveMailbox<String> perPlace = new PlaceSaveMailbox<>();
        perPlace.begin("acct-a", "place-1");
        check(perPlace.inFlight("acct-a", "place-1"),
            "saving place is in flight");
        check(!perPlace.inFlight("acct-a", "place-2"),
            "another place is not blocked by the save");
        check(!perPlace.inFlight("acct-b", "place-1"),
            "another account is not blocked by the save");
        perPlace.publish(new PlaceSaveMailbox.Outcome<>(
            "acct-a", "place-1", "西湖", true, true, "place-1"));
        check(!perPlace.inFlight("acct-a", "place-1"),
            "settled place clears its in-flight mark");
        cases++;

        // A detail that stayed open settles its own place the same
        // way, holding nothing for the list page.
        perPlace.begin("acct-a", "place-2");
        perPlace.settle("acct-a", "place-2");
        check(!perPlace.inFlight("acct-a", "place-2"),
            "self-settled place clears its in-flight mark");
        cases++;

        System.out.println("PlaceSaveMailboxHostTest: "
            + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
