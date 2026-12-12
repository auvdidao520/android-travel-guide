"""Host regression guard for issue #234.

Export composed a v3 file from ItineraryDayStore.load(), which read
route, day layout and visit marks in separate SELECTs with no read
transaction. A concurrent edit committing between those reads could
splice an old layout with new visit progress into a trip state that
was never saved. Export must read through one SQLite snapshot:
loadSnapshot() wraps load() in a non-exclusive read transaction, and
prepareExport() uses it instead of the bare load().
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DAY_STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryDayStore.java').read_text(encoding='utf-8')
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class ExportSnapshot(unittest.TestCase):
    def test_load_snapshot_wraps_load_in_read_transaction(self):
        match = re.search(r'static State loadSnapshot\(.*?\{.*?\n    \}\n', DAY_STORE, re.S)
        self.assertIsNotNone(match, 'loadSnapshot not found')
        body = match.group(0)
        self.assertIn('beginTransactionNonExclusive()', body)
        self.assertIn('load(store, id)', body)
        self.assertIn('setTransactionSuccessful()', body)
        self.assertIn('endTransaction()', body)
        # Already inside a caller transaction: that snapshot governs.
        self.assertIn('inTransaction()', body)

    def test_export_reads_through_snapshot(self):
        export = re.search(r'private void prepareExport\(.*?\{.*?\n    \}\n', HISTORY, re.S).group(0)
        self.assertIn('ItineraryDayStore.loadSnapshot(store, id)', export)
        self.assertNotIn('ItineraryDayStore.load(store, id)', export)


if __name__ == '__main__':
    unittest.main()
