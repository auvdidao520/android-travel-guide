"""Host regression for issue #336: the 「加载更早行程」 footer must count
only trips older than the oldest shown, not total-minus-shown. A newer
trip saved while paging raised the total, so the footer claimed one more
older trip that paging could never reach. The cursor fragment is
extracted verbatim from DeviceItineraryStore and run against SQLite;
the activity wiring is checked in source. Not an Android runtime test.
"""
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'DeviceItineraryStore.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def constant(name):
    match = re.search(rf'{name}\s*=\s*"([^"]*)"', STORE)
    assert match, f'DeviceItineraryStore must define {name}'
    return match.group(1)


class OlderCount(unittest.TestCase):
    def test_newer_save_is_not_counted_as_older(self):
        older_than = constant('OLDER_THAN_CURSOR')
        db = sqlite3.connect(':memory:')
        db.execute('CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,'
                   ' created_at INTEGER NOT NULL)')
        base = 1_765_000_000_000
        ids = [db.execute('INSERT INTO trips (created_at) VALUES (?)',
                          (base + i,)).lastrowid for i in range(61)]
        # First page 60, then the one older trip is loaded: oldest shown
        # is ids[0]; nothing is older than it.
        cursor = (base, base, ids[0])
        count = db.execute(
            f'SELECT COUNT(*) FROM trips WHERE {older_than}', cursor).fetchone()[0]
        self.assertEqual(0, count)
        # A newer save meanwhile must not become an "older" remainder.
        db.execute('INSERT INTO trips (created_at) VALUES (?)', (base + 10_000,))
        count = db.execute(
            f'SELECT COUNT(*) FROM trips WHERE {older_than}', cursor).fetchone()[0]
        self.assertEqual(0, count, 'newer save is not behind 加载更早')
        db.close()

    def test_store_counts_older_than_cursor(self):
        self.assertIn('countOlderThan', STORE,
                      'store must count rows below the loaded cursor')

    def test_footer_uses_older_count_not_total_difference(self):
        self.assertIn('countOlderThan', ACTIVITY)
        self.assertNotIn('store.count()', ACTIVITY,
                         'total-minus-shown mislabels newer saves as older (#336)')
        self.assertNotIn('total - entries.size()', ACTIVITY)
        self.assertIn('countItinerariesBefore', ACTIVITY,
                      'legacy footer counts below its cursor too')
        self.assertNotIn('countItineraries()', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
