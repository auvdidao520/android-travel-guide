package com.example.travelguide.itinerary;

/**
 * Regression for issue #496: 「保存安排」 was tapped, rotation recreated
 * the multi-day page while the write was still in flight, and when
 * that write then failed the old page's callback was discarded -- the
 * restored page showed only the generic unsaved-draft hint, never
 * saying the save the user just tapped had not landed. The outcome
 * of an accepted save must reach the surviving page exactly once
 * (live, or held for its attach), a page for another trip must not
 * consume it, and the in-flight mark must tell the restored page a
 * save is still settling so it cannot start a second write.
 */
public final class ItineraryDaysSaveMailboxHostTest {
    private static int cases;

    public static void main(String[] args) {
        ItineraryDaysSaveMailbox mailbox = new ItineraryDaysSaveMailbox();

        // Save starts on the old page; rotation destroys it before the
        // write settles, so the failure is held for the restored page.
        mailbox.begin(7, "draft-a");
        check(mailbox.inFlight(7), "started save is in flight for its trip");
        check(!mailbox.inFlight(8), "another trip has no save in flight");
        cases++;
        mailbox.publish(outcome(7, false, "暂时无法保存，未丢弃当前编辑。"));
        check(!mailbox.inFlight(7), "settled save is no longer in flight");
        cases++;

        // A page for a different trip must not consume the outcome.
        String[] seen = {null};
        mailbox.attach(outcome -> {
            if (outcome.tripId != 8) return false;
            seen[0] = outcome.message;
            return true;
        });
        check(seen[0] == null, "other trip's page does not take the outcome");
        cases++;

        // The restored page for the same trip receives it exactly once.
        mailbox.attach(outcome -> {
            if (outcome.tripId != 7) return false;
            seen[0] = outcome.message;
            check(!outcome.success, "held outcome keeps the failure");
            check("draft-a".equals(outcome.draftJson),
                "held outcome keeps the draft it tried to save");
            return true;
        });
        check("暂时无法保存，未丢弃当前编辑。".equals(seen[0]),
            "restored page sees the save failure");
        seen[0] = null;
        mailbox.attach(outcome -> { seen[0] = outcome.message; return true; });
        check(seen[0] == null, "outcome is delivered exactly once");
        cases++;

        // Outcome arriving while the restored page is already attached
        // is delivered live, not held for a later page.
        mailbox.begin(7, "draft-b");
        mailbox.publish(outcome(7, true, "已保存到本机。"));
        check("已保存到本机。".equals(seen[0]),
            "attached page receives the outcome live");
        seen[0] = null;
        mailbox.attach(outcome -> { seen[0] = outcome.message; return true; });
        check(seen[0] == null, "live outcome is not redelivered");
        cases++;

        // Detaching the destroyed page must not detach its successor:
        // rotation attaches the new page before destroying the old.
        ItineraryDaysSaveMailbox.Listener successor = outcome -> {
            seen[0] = outcome.message;
            return true;
        };
        mailbox.attach(successor);
        mailbox.detach(outcome -> true);
        mailbox.begin(7, "draft-c");
        mailbox.publish(outcome(7, false, "行程已更新。"));
        check("行程已更新。".equals(seen[0]),
            "successor still receives after old page detach");
        cases++;

        // The page that started the save and stayed alive settles it
        // itself: in-flight clears and nothing is held or redelivered.
        seen[0] = null;
        mailbox.begin(7, "draft-d");
        mailbox.settle(7);
        check(!mailbox.inFlight(7), "self-settled save clears in flight");
        mailbox.attach(outcome -> { seen[0] = outcome.message; return true; });
        check(seen[0] == null, "self-settled save holds no outcome");
        cases++;

        System.out.println("ItineraryDaysSaveMailboxHostTest: "
            + cases + " cases passed");
    }

    private static ItineraryDaysSaveMailbox.Outcome outcome(
            long tripId, boolean success, String message) {
        return new ItineraryDaysSaveMailbox.Outcome(
            tripId, "draft-a", "before", "route", success, message);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
