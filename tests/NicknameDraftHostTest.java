package com.example.travelguide.accounts;

/**
 * Regression for issue #216: on the profile page, editing the nickname
 * without saving and then picking a new avatar silently restored the
 * old nickname, because the avatar save re-rendered the profile from
 * the stored record. Re-rendering must keep an unsaved nickname draft
 * for the same account, without submitting it.
 */
public final class NicknameDraftHostTest {
    private static int cases;

    public static void main(String[] args) {
        // Avatar saved while a new nickname is still unsaved: the draft
        // wins over the stored nickname on re-render.
        check("新昵称".equals(NicknameDraft.resolve(7, "旧昵称", 7, "旧昵称", "新昵称")),
            "unsaved nickname survives the avatar-save re-render");
        cases++;

        // Nickname itself saved: stored value and draft agree.
        check("新昵称".equals(NicknameDraft.resolve(7, "新昵称", 7, "旧昵称", "新昵称")),
            "saved nickname shows after its own save");
        cases++;

        // No edit in progress: the stored nickname shows.
        check("旧昵称".equals(NicknameDraft.resolve(7, "旧昵称", 7, "旧昵称", "旧昵称")),
            "unedited nickname shows the stored value");
        check("旧昵称".equals(NicknameDraft.resolve(7, "旧昵称", -1, null, null)),
            "first profile render shows the stored value");
        cases++;

        // Issue #345: the same triple restored from saved state after
        // rotation (no old field) still restores the unsaved text for
        // the same account, including an edit cleared to empty, and
        // never submits it.
        check("写了一半".equals(NicknameDraft.resolve(7, "旧昵称", 7, "旧昵称", "写了一半")),
            "restored unsaved nickname survives rotation");
        check("".equals(NicknameDraft.resolve(7, "旧昵称", 7, "旧昵称", "")),
            "nickname cleared to empty survives rotation");
        cases++;

        // Issue #655: after a landed save whose re-read failed, the
        // draft baseline is the submitted input. Text unchanged from
        // it gives way to the stored (normalised) value; a newer
        // nickname typed into the still-visible field after the
        // failure differs from the baseline and survives the
        // recovered render, unsaved.
        check("新昵称".equals(NicknameDraft.resolve(7, "新昵称", 7, " 新昵称 ", " 新昵称 ")),
            "submitted input unchanged shows the stored normalised nickname");
        check("又改的".equals(NicknameDraft.resolve(7, "新昵称", 7, " 新昵称 ", "又改的")),
            "nickname typed after the failed re-read survives recovery");
        cases++;

        // #800: the save landed while a recreated page was editing.
        // Even another stale intermediate render must not treat a
        // deliberate return to the old name as an untouched field.
        String submitted = " 阿明同学 ";
        String early = NicknameDraft.afterRead(7, "阿明", 7, "阿明同学", true);
        check("阿明".equals(NicknameDraft.resolve(7, early, 7, "阿明", "阿明")),
            "a second rotation sees the write before its outcome");
        check("阿明".equals(NicknameDraft.resolve(7, "阿明同学", 7, null, "阿明")),
            "a newer draft survives a save consumed during handoff");
        cases++;
        String accepted = NicknameDraft.afterSave(7, "阿明", 7, submitted, true);
        check(submitted.equals(accepted), "successful save advances the comparison baseline");
        String interim = NicknameDraft.afterRead(7, accepted, 7, "阿明", true);
        check(accepted.equals(interim), "queued old profile cannot roll back the baseline");
        for (String input : new String[]{"阿明", "阿青", "", submitted}) {
            String shown = NicknameDraft.resolve(7, interim, 7, accepted, input);
            String stored = NicknameDraft.afterRead(7, interim, 7, "阿明同学", false);
            String expected = input.equals(submitted) ? "阿明同学" : input;
            check(expected.equals(NicknameDraft.resolve(7, stored, 7, interim, shown)),
                "only the submitted draft yields to the stored value: " + input);
            cases++;
        }
        check("旧".equals(NicknameDraft.afterSave(7, "旧", 7, "新", false)),
            "failure keeps the old baseline");
        check("旧".equals(NicknameDraft.afterSave(7, "旧", 8, "新", true)),
            "another account's save cannot rebase this field");
        check("乙".equals(NicknameDraft.afterRead(7, accepted, 8, "乙", true)),
            "queued reads do not cross accounts");
        cases++;

        // A draft from another account never leaks into this profile.
        check("乙昵称".equals(NicknameDraft.resolve(8, "乙昵称", 7, "旧昵称", "新昵称")),
            "another account's draft is not restored");
        cases++;

        System.out.println("NicknameDraftHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
