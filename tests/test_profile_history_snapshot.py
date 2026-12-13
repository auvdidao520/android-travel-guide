"""Issue #482: 「我的」 history total and previews came from two
separate reads (count() then list()). A save/import committing
between them rendered a total of 2 above 3 previews.

Total and newest previews must come from one consistent read, the
way saved places already do (#260): a single SELECT carrying the
exact count alongside the newest rows is one read snapshot, so a
concurrent commit lands either wholly before or wholly after it.
"""
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide'
           '/DeviceProfileActivity.java').read_text(encoding='utf-8')
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         '/DeviceItineraryStore.java').read_text(encoding='utf-8')


class ProfileHistorySnapshot(unittest.TestCase):
    def test_store_snapshot_is_one_statement_with_exact_total(self):
        # snapshot() delegates the one statement to snapshotQuery
        # since #805 (day layout in the same read); check both.
        match = re.search(r'Snapshot snapshot\(int limit\) \{.*?'
                          r'\n    private Snapshot snapshotQuery.*?\n    \}\n',
                          STORE, re.S)
        self.assertIsNotNone(match, 'DeviceItineraryStore.snapshot not found')
        body = match.group(0)
        self.assertIn('(SELECT COUNT(*) FROM trips)', body)
        self.assertEqual(1, body.count('rawQuery'),
                         'total+previews must come from one statement')
        self.assertIn('HISTORY_ORDER', body)

    def test_profile_history_reads_through_snapshot(self):
        refresh = re.search(r'private void refreshCounts\(\) \{.*?\n    \}\n',
                            PROFILE, re.S).group(0)
        # Only the history block: the notes block legitimately lists
        # its own store (total and previews from that one list).
        history = refresh.split('String places')[0]
        self.assertIn('store.snapshot(ProfilePreview.RECENT_LIMIT)', history)
        self.assertNotIn('store.count()', history)
        self.assertNotIn('store.list()', history)

    def test_single_statement_cannot_straddle_a_commit(self):
        # Host SQLite simulation: count-then-list straddles a commit
        # (2 above 3 rows); the one-statement form cannot.
        db = sqlite3.connect(':memory:')
        db.execute('CREATE TABLE trips (id INTEGER PRIMARY KEY,'
                   ' created_at INTEGER NOT NULL)')
        db.executemany('INSERT INTO trips VALUES (?, ?)', [(1, 10), (2, 20)])
        total = db.execute('SELECT COUNT(*) FROM trips').fetchone()[0]
        db.execute('INSERT INTO trips VALUES (3, 30)')
        rows = db.execute('SELECT id FROM trips ORDER BY created_at DESC,'
                          ' id DESC LIMIT 3').fetchall()
        self.assertEqual((2, 3), (total, len(rows)), 'the #482 splice')
        snap = db.execute(
            'SELECT id, (SELECT COUNT(*) FROM trips) AS total FROM trips'
            ' ORDER BY created_at DESC, id DESC LIMIT 3').fetchall()
        self.assertEqual(3, snap[0][1])
        self.assertEqual(3, len(snap))
        db.close()


if __name__ == '__main__':
    unittest.main()
