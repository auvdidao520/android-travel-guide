package com.example.travelguide.notes;

import java.util.Set;

/**
 * Issue #226: a draft photo imported over 24h ago but not yet saved
 * into a note was pruned as an orphan during the same recreation that
 * restored the draft referencing it. Prune candidates must exclude
 * every photo the restored draft (or a pending save) still references;
 * genuinely abandoned old files still prune, recent files never do.
 * Persisted note references stay guarded by deleteUnattachedPhoto.
 */
public final class OrphanPhotoPruneHostTest {
    private static int cases;
    private static final String DRAFT = "11111111-2222-3333-4444-555555555555";
    private static final String ORPHAN = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final long CUTOFF = 1_000_000L;

    public static void main(String[] args) {
        long old = CUTOFF - 1;
        long recent = CUTOFF + 1;
        // Old draft photo, still referenced by the restored draft: keep.
        check(null, OrphanPhotoPrune.candidateId(DRAFT + ".jpg", old, CUTOFF, Set.of(DRAFT)));
        check(null, OrphanPhotoPrune.candidateId(DRAFT + ".jpg.new", old, CUTOFF, Set.of(DRAFT)));
        check(null, OrphanPhotoPrune.candidateId(DRAFT + ".jpg.bak", old, CUTOFF, Set.of(DRAFT)));
        // Old and referenced by neither draft nor (checked later) a note: prune.
        check(ORPHAN, OrphanPhotoPrune.candidateId(ORPHAN + ".jpg", old, CUTOFF, Set.of(DRAFT)));
        check(ORPHAN, OrphanPhotoPrune.candidateId(ORPHAN + ".jpg", old, CUTOFF, Set.of()));
        check(ORPHAN, OrphanPhotoPrune.candidateId(ORPHAN + ".jpg", old, CUTOFF, null));
        // Recent files are never candidates, draft or not.
        check(null, OrphanPhotoPrune.candidateId(ORPHAN + ".jpg", recent, CUTOFF, Set.of()));
        check(null, OrphanPhotoPrune.candidateId(ORPHAN + ".jpg", CUTOFF, CUTOFF, Set.of()));
        // Foreign / malformed names are left alone.
        check(null, OrphanPhotoPrune.candidateId("notes.txt", old, CUTOFF, Set.of()));
        check(null, OrphanPhotoPrune.candidateId("not-a-uuid.jpg", old, CUTOFF, Set.of()));
        check(null, OrphanPhotoPrune.candidateId(null, old, CUTOFF, Set.of()));
        System.out.println("OrphanPhotoPruneHostTest: " + cases + " cases passed");
    }

    private static void check(Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
    }
}
