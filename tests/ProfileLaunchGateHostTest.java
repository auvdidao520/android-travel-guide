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

        System.out.println("ProfileLaunchGateHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected + "> but was <" + actual + ">");
    }
}
