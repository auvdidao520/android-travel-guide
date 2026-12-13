package com.example.travelguide.accounts;

/**
 * Which nickname the profile field shows when the profile re-renders.
 * Pure Java so the rule can be host-tested without Android.
 *
 * <p>Saving an avatar re-renders the whole profile from the stored
 * record; an edited-but-unsaved nickname must survive that re-render
 * instead of silently reverting to the stored value (issue #216).
 * The draft is only ever displayed, never submitted on the user's
 * behalf, and never carried across accounts.
 */
final class NicknameDraft {
    private NicknameDraft() { }

    // On success it is the submitted text, not the previous database
    // value, that is now unedited (#800). Keep raw input as the baseline
    // so unchanged text still yields to the stored, normalised value.
    static String afterSave(long accountId, String baseline,
                            long writerId, String submitted, boolean succeeded) {
        return succeeded && writerId == accountId ? submitted : baseline;
    }

    // While the save or a newer read is outstanding, a profile read
    // can see either side of the write. Neither is authoritative yet.
    static String afterRead(long accountId, String baseline,
                            long readerId, String stored, boolean provisional) {
        return provisional && accountId == readerId && baseline != null ? baseline : stored;
    }

    /**
     * @param accountId       account whose profile is being rendered
     * @param savedNickname   nickname currently stored for that account
     * @param draftAccountId  account the previous field belonged to, or -1
     * @param draftSaved      stored nickname when the draft was typed
     * @param draftText       text left in the previous field, or null
     */
    static String resolve(long accountId, String savedNickname,
                          long draftAccountId, String draftSaved, String draftText) {
        boolean unsavedEdit = draftText != null && draftAccountId == accountId
                && !draftText.equals(draftSaved);
        return unsavedEdit ? draftText : savedNickname;
    }
}
