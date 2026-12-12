package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression for issue #424: a history export whose document write
 * failed halfway while the page rotated delivered its warning only
 * to the destroyed instance, so the restored page said nothing
 * about the incomplete target file. The transfer outcome must be
 * held in-process and delivered exactly once to the page that is
 * actually resumed; the write itself is never repeated.
 */
public final class HistoryTransferMailboxHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Rotation during the write: old instance detached, result
        // lands with nobody listening, restored page attaches and
        // receives the failure warning exactly once.
        HistoryTransferMailbox mailbox = new HistoryTransferMailbox();
        List<String> oldPage = new ArrayList<>();
        HistoryTransferMailbox.Listener oldListener =
            (status, reload) -> oldPage.add(status);
        mailbox.attach(oldListener);
        long write = mailbox.begin();
        check(mailbox.inFlight(), "write in flight");
        mailbox.detach(oldListener);
        mailbox.publish(write, "导出未完成，目标文件可能不完整。", false);
        check(oldPage.isEmpty(), "destroyed page receives nothing");
        check(!mailbox.inFlight(), "settled write no longer in flight");
        List<String> restored = new ArrayList<>();
        mailbox.attach((status, reload) -> restored.add(status));
        check(restored.equals(List.of("导出未完成，目标文件可能不完整。")),
            "restored page sees the incomplete-file warning");
        List<String> third = new ArrayList<>();
        mailbox.attach((status, reload) -> third.add(status));
        check(third.isEmpty(), "outcome delivered exactly once");

        // No rotation: the resumed page hears the result at once,
        // including the import reload flag.
        HistoryTransferMailbox direct = new HistoryTransferMailbox();
        List<String> seen = new ArrayList<>();
        direct.attach((status, reload) -> seen.add(status + "|" + reload));
        long directWrite = direct.begin();
        direct.publish(directWrite, "已导入为新的本机行程，原有记录未更改。", true);
        check(seen.equals(List.of("已导入为新的本机行程，原有记录未更改。|true")),
            "resumed page receives outcome immediately");

        // Paused under another page: held until the next attach.
        HistoryTransferMailbox held = new HistoryTransferMailbox();
        HistoryTransferMailbox.Listener paused =
            (status, reload) -> seen.add("paused:" + status);
        held.attach(paused);
        held.detach(paused);
        long heldWrite = held.begin();
        held.publish(heldWrite, "整份行程已导出。", false);
        List<String> back = new ArrayList<>();
        held.attach((status, reload) -> back.add(status));
        check(back.equals(List.of("整份行程已导出。")),
            "held outcome delivered on return");

        // Issue #616: an import occupies the shared transfer state
        // while it runs, but its outcome travels through
        // HistoryPendingImport, not this mailbox. Settling that one
        // import must release the shared busy flag -- without
        // publishing a second outcome here -- so a history page
        // opened after the import finished can import/export again.
        HistoryTransferMailbox importing = new HistoryTransferMailbox();
        long importToken = importing.begin();
        check(importing.inFlight(), "import occupies shared transfer state");
        importing.settle(importToken);
        check(!importing.inFlight(),
            "finished import releases shared transfer state");
        List<String> afterImport = new ArrayList<>();
        importing.attach((status, reload) -> afterImport.add(status));
        check(afterImport.isEmpty(),
            "settling an import publishes no mailbox outcome");
        long nextToken = importing.begin();
        check(importing.inFlight(), "next transfer can begin after import");
        importing.settle(importToken);
        check(importing.inFlight(),
            "stale import token cannot release a newer transfer");
        importing.publish(nextToken, "整份行程已导出。", false);
        check(!importing.inFlight(), "newer transfer settles by its token");

        // A stale publish still delivers its own outcome, but must
        // not clear a newer transfer's busy flag either.
        HistoryTransferMailbox overlapped = new HistoryTransferMailbox();
        long first = overlapped.begin();
        long second = overlapped.begin();
        List<String> overlappedSeen = new ArrayList<>();
        overlapped.attach((status, reload) -> overlappedSeen.add(status));
        overlapped.publish(first, "整份行程已导出。", false);
        check(overlappedSeen.equals(List.of("整份行程已导出。")),
            "stale outcome still delivered once");
        check(overlapped.inFlight(),
            "stale publish does not release the newer transfer");
        overlapped.settle(second);
        check(!overlapped.inFlight(), "newer transfer releases by token");

        // Issue #635: page A adopted page B's import occupation
        // while it ran. The import outcome travels elsewhere, so
        // settle must still notify the resumed waiting page --
        // by token -- or A's copied occupation never releases.
        HistoryTransferMailbox waiting = new HistoryTransferMailbox();
        List<Long> settledTokens = new ArrayList<>();
        waiting.attach(new HistoryTransferMailbox.Listener() {
            @Override public void onOutcome(String status, boolean reload) { }
            @Override public void onSettled(long token) {
                settledTokens.add(token);
            }
        });
        long adopted = waiting.begin();
        check(waiting.activeToken() == adopted,
            "waiting page can record the adopted token");
        waiting.settle(adopted);
        check(settledTokens.equals(List.of(adopted)),
            "settling an import notifies the waiting page by token");
        check(waiting.activeToken() == 0, "no token owns a settled mailbox");
        // An export publish notifies settlement the same way, so
        // an adopted export occupation releases by token too.
        long exported = waiting.begin();
        waiting.publish(exported, "整份行程已导出。", false);
        check(settledTokens.equals(List.of(adopted, exported)),
            "publishing an export notifies settlement by token");

        System.out.println("HistoryTransferMailboxHostTest: " + cases + " cases passed");
    }

    private static void check(boolean passed, String label) {
        cases++;
        if (!passed) throw new AssertionError(label);
    }
}
