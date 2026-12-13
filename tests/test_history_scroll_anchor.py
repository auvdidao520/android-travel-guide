"""Issue #488: history rotation kept the loaded range but restarted
at the top. The visible record must ride in saved state and the
recreated list must scroll back to it without re-paging."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class HistoryScrollAnchorWiring(unittest.TestCase):
    def test_anchor_saved_and_restored(self):
        self.assertIn('state.putLong(ANCHOR_ID, anchor.tripId);', HISTORY)
        self.assertIn('HistoryScrollAnchor.restore(', HISTORY)
        # The captured anchor (restored after recreation, or the
        # visible record captured before a same-instance refresh,
        # #729) resolves against the refreshed row ids.
        self.assertIn('anchor.resolveIndex(rowIds)', HISTORY)
        self.assertIn('HistoryScrollAnchor anchor = captureAnchor();', HISTORY)

    def test_rows_tracked_by_trip_id(self):
        self.assertIn('rowViews.add(row);', HISTORY)
        self.assertIn('rowIds.add(item.id);', HISTORY)


if __name__ == '__main__':
    unittest.main()
