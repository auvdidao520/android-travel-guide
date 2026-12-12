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
        mailbox.begin();
        check(mailbox.inFlight(), "write in flight");
        mailbox.detach(oldListener);
        mailbox.publish("导出未完成，目标文件可能不完整。", false);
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
        direct.begin();
        direct.publish("已导入为新的本机行程，原有记录未更改。", true);
        check(seen.equals(List.of("已导入为新的本机行程，原有记录未更改。|true")),
            "resumed page receives outcome immediately");

        // Paused under another page: held until the next attach.
        HistoryTransferMailbox held = new HistoryTransferMailbox();
        HistoryTransferMailbox.Listener paused =
            (status, reload) -> seen.add("paused:" + status);
        held.attach(paused);
        held.detach(paused);
        held.begin();
        held.publish("整份行程已导出。", false);
        List<String> back = new ArrayList<>();
        held.attach((status, reload) -> back.add(status));
        check(back.equals(List.of("整份行程已导出。")),
            "held outcome delivered on return");

        System.out.println("HistoryTransferMailboxHostTest: " + cases + " cases passed");
    }

    private static void check(boolean passed, String label) {
        cases++;
        if (!passed) throw new AssertionError(label);
    }
}
