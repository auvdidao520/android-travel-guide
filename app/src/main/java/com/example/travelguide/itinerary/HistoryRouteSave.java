package com.example.travelguide.itinerary;

/**
 * Decision for saving a history route edit, kept pure so it is
 * host-testable. The write is a compare-and-swap against the route the
 * page loaded ({@code expectedJson}); but rotation during a queued save
 * can leave the recreated page holding that stale baseline after the
 * original write already landed (#254). If the store already holds
 * exactly the proposed route, that save succeeded -- report it, do not
 * CAS the same content against the old baseline and call the zero-row
 * update a failure. A different stored route is a real conflict, and a
 * saved day layout freezes the route regardless (#96).
 */
final class HistoryRouteSave {
    private HistoryRouteSave() {}

    enum Decision { WRITE, ALREADY_SAVED, CONFLICT, READ_ONLY }

    static Decision decide(boolean frozen, String storedJson,
            String expectedJson, String proposedJson) {
        if (frozen) return Decision.READ_ONLY;
        if (proposedJson != null && proposedJson.equals(storedJson))
            return Decision.ALREADY_SAVED;
        if (expectedJson != null && expectedJson.equals(storedJson))
            return Decision.WRITE;
        return Decision.CONFLICT;
    }

    /**
     * Status line for a save that did not commit (#444). A real
     * conflict -- baseline, stored and proposed routes all differ --
     * can never succeed by retrying with the stale baseline, so it
     * must not wear the retryable wording: name the conflict, keep
     * the unsaved edit on the page, and send the user back to reopen
     * the newer stored route before re-applying. Only a transient
     * storage failure is retryable.
     */
    static String failureMessage(boolean conflict) {
        return conflict
            ? "行程已被其他编辑更新，本次修改未保存、仍保留在本页。"
                + "请从历史行程重新打开核对新版，再重新应用修改；直接重试不会覆盖新版。"
            : "未能保存。请重试，或从历史行程重新打开。";
    }

    /**
     * Title a route edit leaves behind (#459). A stored title that
     * differs from the old route's auto-generated stop summary was
     * explicitly given (e.g. an imported trip's name) and survives
     * reordering/replacing stops; only the auto summary itself
     * follows the edited route. An unknown old summary preserves
     * the stored title rather than guessing a rename.
     */
    static String titleAfterEdit(String storedTitle, String beforeTitle,
            String editedTitle) {
        return beforeTitle != null && beforeTitle.equals(storedTitle)
            ? editedTitle : storedTitle;
    }
}
