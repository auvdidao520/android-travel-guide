package com.example.travelguide.itinerary;

/**
 * Regression for issue #342: tapping 「导出行程文件」 in history and
 * rotating while the file was still being prepared (system picker not
 * yet shown) silently swallowed the export -- the old instance dropped
 * its prepared payload and the recreated instance had nothing to
 * resume, so no picker and no message appeared. The preparing trip id
 * must be part of the saved state so the recreated instance
 * re-prepares the same export and opens the picker at most once.
 */
public final class HistoryPendingExportHostTest {
    private static int cases;

    public static void main(String[] args) {
        // The preparing export round-trips through saved state and still
        // targets the same trip, not another one.
        HistoryPendingExport preparing = HistoryPendingExport.begin(42);
        HistoryPendingExport rotated = HistoryPendingExport.restore(preparing.tripId);
        check(rotated != null && rotated.tripId == 42,
            "preparing trip id survives recreation");
        check(rotated.belongsTo(42), "restored export belongs to its trip");
        check(!rotated.belongsTo(43), "restored export does not belong to another trip");
        cases++;

        // Rotating twice while preparing keeps the same pending export.
        HistoryPendingExport rotatedBack = HistoryPendingExport.restore(rotated.tripId);
        check(rotatedBack != null && rotatedBack.tripId == 42,
            "second recreation keeps the export");
        cases++;

        // Nothing preparing (or a corrupt saved id) means nothing to resume:
        // no picker may open for a trip the user never chose to export.
        check(HistoryPendingExport.begin(0) == null, "no trip means no pending export");
        check(HistoryPendingExport.begin(-1) == null, "negative trip means no pending export");
        check(HistoryPendingExport.restore(0) == null, "no saved export means nothing to resume");
        check(HistoryPendingExport.restore(-7) == null, "corrupt saved id means nothing to resume");
        cases++;

        System.out.println("HistoryPendingExportHostTest: " + cases + " cases passed");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
