package com.example.travelguide;

/**
 * Regression for issue #258: the per-record 「打开游记」 action on
 * 「我的」 passes no trigger view, so nothing was disabled while the
 * saved pins loaded and a quick double tap launched two identical
 * notebook pages. The launch gate is pure state: only the first
 * attempt while a launch is in flight proceeds, and finishing (the
 * page launched, or the attempt abandoned) re-arms the next tap.
 */
public final class ProfileLaunchGateHostTest {
    private static int cases;

    public static void main(String[] args) {
        ProfileLaunchGate gate = new ProfileLaunchGate();
        check("first tap proceeds", true, gate.tryBegin());
        check("double tap blocked", false, gate.tryBegin());
        check("third tap blocked", false, gate.tryBegin());
        gate.finish();
        check("tap after launch proceeds", true, gate.tryBegin());
        check("in flight again blocks", false, gate.tryBegin());
        gate.finish();
        gate.finish();
        check("double finish still re-arms once", true, gate.tryBegin());
        check("and blocks again", false, gate.tryBegin());

        // Issue #481: the keyed form gates one in-flight saved-map
        // open per place. The same place double-tapped is refused
        // until delivery releases it; another place still proceeds,
        // and releasing one key never re-arms another.
        ProfileLaunchGate keyed = new ProfileLaunchGate();
        check("first tap on a place proceeds", true, keyed.tryBegin("pin-a"));
        check("double tap on same place blocked", false, keyed.tryBegin("pin-a"));
        check("different place proceeds", true, keyed.tryBegin("pin-b"));
        check("different place double tap blocked", false, keyed.tryBegin("pin-b"));
        keyed.finish("pin-a");
        check("tap after delivery proceeds", true, keyed.tryBegin("pin-a"));
        check("other place still gated", false, keyed.tryBegin("pin-b"));
        keyed.finish("pin-b");
        keyed.finish("pin-b");
        check("double finish re-arms once", true, keyed.tryBegin("pin-b"));
        check("and blocks again", false, keyed.tryBegin("pin-b"));
        check("null key gates as one request", true, keyed.tryBegin(null));
        check("null key double tap blocked", false, keyed.tryBegin(null));
        keyed.finish(null);
        check("null key re-armed", true, keyed.tryBegin(null));

        // Issue #627: map tapped first, notes second, both reads
        // land while the page is paused. One resume must launch
        // only the last tap (notes); the map outcome is released,
        // not stacked. Completion order does not matter -- click
        // order does.
        ProfileLaunchGate launches = new ProfileLaunchGate();
        java.util.List<String> launched = new java.util.ArrayList<>();
        java.util.List<String> released = new java.util.ArrayList<>();
        long mapClaim = launches.claimLaunch();
        long notesClaim = launches.claimLaunch();
        check("last tap is the latest claim", true, launches.isLatestLaunch(notesClaim));
        check("earlier tap is superseded", false, launches.isLatestLaunch(mapClaim));
        launches.deferLaunch(mapClaim,
            () -> launched.add("map"), () -> released.add("map"));
        check("superseded map released at once", java.util.List.of("map"), released);
        launches.deferLaunch(notesClaim,
            () -> launched.add("notes"), () -> released.add("notes"));
        Runnable pending = launches.takePendingLaunch();
        check("one pending launch restored", true, pending != null);
        pending.run();
        check("only the last tap launches", java.util.List.of("notes"), launched);
        check("pending launch taken once", true, launches.takePendingLaunch() == null);
        check("delivered launch is not released", java.util.List.of("map"), released);

        // Reverse completion: notes lands first and defers, then
        // the earlier map read lands -- still only notes.
        ProfileLaunchGate reversed = new ProfileLaunchGate();
        java.util.List<String> launched2 = new java.util.ArrayList<>();
        java.util.List<String> released2 = new java.util.ArrayList<>();
        long map2 = reversed.claimLaunch();
        long notes2 = reversed.claimLaunch();
        reversed.deferLaunch(notes2,
            () -> launched2.add("notes"), () -> released2.add("notes"));
        reversed.deferLaunch(map2,
            () -> launched2.add("map"), () -> released2.add("map"));
        Runnable pending2 = reversed.takePendingLaunch();
        check("reversed completion still restores one launch", true, pending2 != null);
        pending2.run();
        check("reversed completion launches last tap only",
            java.util.List.of("notes"), launched2);
        check("reversed completion releases earlier tap",
            java.util.List.of("map"), released2);

        // A single tap still defers and launches normally, and a
        // fresh tap supersedes a launch deferred from before it.
        ProfileLaunchGate single = new ProfileLaunchGate();
        java.util.List<String> launched3 = new java.util.ArrayList<>();
        java.util.List<String> released3 = new java.util.ArrayList<>();
        long only = single.claimLaunch();
        single.deferLaunch(only,
            () -> launched3.add("map"), () -> released3.add("map"));
        long fresh = single.claimLaunch();
        check("fresh tap releases the deferred launch",
            java.util.List.of("map"), released3);
        check("superseded deferred launch is gone",
            true, single.takePendingLaunch() == null);
        single.deferLaunch(fresh,
            () -> launched3.add("notes"), () -> released3.add("notes"));
        Runnable pending3 = single.takePendingLaunch();
        check("fresh tap defers normally", true, pending3 != null);
        pending3.run();
        check("fresh tap launches on resume",
            java.util.List.of("notes"), launched3);

        System.out.println("ProfileLaunchGateHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
