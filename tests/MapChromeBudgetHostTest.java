package com.example.travelguide.places;

/** Run without Android: these are the same inputs the real map measures. */
public final class MapChromeBudgetHostTest {
    public static void main(String[] args) {
        check(650, 200, 122, 155, 128, false, 155, 128); // tall: both keep natural size
        check(403, 192, 124, 147, 0, false, 79, 0); // t5-like landscape: trip scrolls under search
        check(403, 192, 124, 147, 128, true, 101, 102); // both open, keep fixed dock intact
        check(310, 160, 120, 0, 150, true, 0, 142); // old pin-only case, search temporarily yields
        check(310, 160, 120, 0, 0, false, 0, 0); // collapse immediately restores search
        check(240, 170, 118, 100, 25, true, 37, 25); // spare share goes to longer panel
        check(150, 180, 118, 100, 128, true, 0, 0); // never produce negative viewport sizes
        for (int height = 210; height <= 560; height += 7) {
            for (int trip = 0; trip <= 250; trip += 13) {
                for (int pins = 0; pins <= 130; pins += 9) {
                    MapChromeBudget fit = MapChromeBudget.fit(height, 152, 119, 8, trip, pins, 48);
                    require(fit.tripHeight >= 0 && fit.tripHeight <= trip, "trip bound");
                    require(fit.pinHeight >= 0 && fit.pinHeight <= pins, "pin bound");
                    int room = Math.max(0, height - 152 - 8 - (fit.hideHeader ? 0 : 119));
                    require(fit.tripHeight + fit.pinHeight == Math.min(trip + pins, room),
                        "the visible dock respects the header and uses all available space");
                }
            }
        }
        System.out.println("PASS_MAP_CHROME_BUDGET");
    }

    private static void check(int height, int fixed, int header, int trip, int pins,
            boolean hide, int tripCap, int pinCap) {
        MapChromeBudget fit = MapChromeBudget.fit(height, fixed, header, 8, trip, pins, 48);
        require(fit.hideHeader == hide && fit.tripHeight == tripCap && fit.pinHeight == pinCap,
            "unexpected result for height " + height + " trip " + trip + " pins " + pins);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
