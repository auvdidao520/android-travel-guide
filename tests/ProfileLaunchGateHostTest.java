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

        System.out.println("ProfileLaunchGateHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
