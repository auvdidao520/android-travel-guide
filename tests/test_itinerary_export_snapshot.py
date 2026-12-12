"""Host regression guard for issues #234 and #349.

Export composed a v3 file from ItineraryDayStore.load(), which read
route, day layout and visit marks in separate SELECTs with no read
transaction. A concurrent edit committing between those reads could
splice an old layout with new visit progress into a trip state that
was never saved (#234).

The first fix wrapped load() in beginTransactionNonExclusive(),
believing it deferred; Android documents it as BEGIN IMMEDIATE, so
the read-only export contended for the write slot and failed while
another write transaction was open, even though a readable snapshot
existed (#349). Android has no deferred-transaction API, so
loadSnapshot() now reads route, layout and visits in ONE SELECT
statement: a single statement is one read snapshot and never asks
for the write lock. prepareExport() uses it instead of bare load().
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DAY_STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryDayStore.java').read_text(encoding='utf-8')
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class ExportSnapshot(unittest.TestCase):
    def test_load_snapshot_is_one_statement_without_write_lock(self):
        # #349: BEGIN IMMEDIATE (beginTransactionNonExclusive) must be
        # gone from the export read path; one SELECT joins route,
        # layout and visits so they share a single read snapshot.
        self.assertNotIn('beginTransactionNonExclusive()', DAY_STORE)
        match = re.search(r'static State loadSnapshot\(.*?\{.*?\n    \}\n', DAY_STORE, re.S)
        self.assertIsNotNone(match, 'loadSnapshot not found')
        body = match.group(0)
        # Already inside a caller transaction: that snapshot governs.
        self.assertIn('inTransaction()', body)
        self.assertIn('loadSnapshotOnce', body)
        once = re.search(r'private static State loadSnapshotOnce\(.*?\{.*?\n    \}\n',
                         DAY_STORE, re.S)
        self.assertIsNotNone(once, 'loadSnapshotOnce not found')
        sql = once.group(0)
        self.assertIn('LEFT JOIN', sql)
        self.assertIn('group_concat', sql)
        self.assertEqual(1, sql.count('rawQuery'),
                         'route+layout+visits must come from one statement')

    def test_single_statement_reads_snapshot_while_writer_holds_slot(self):
        # Host SQLite simulation of #349 (not an Android runtime test):
        # a writer holding BEGIN IMMEDIATE blocks another IMMEDIATE but
        # not a single-statement read of the last committed state.
        import os
        import sqlite3
        import tempfile
        path = os.path.join(tempfile.mkdtemp(), 'trips.db')
        writer = sqlite3.connect(path, timeout=0)
        writer.execute('CREATE TABLE trips (id INTEGER PRIMARY KEY, route_json TEXT)')
        writer.execute('CREATE TABLE trip_day_layouts (trip_id INTEGER PRIMARY KEY,'
                       ' layout_json TEXT NOT NULL)')
        writer.execute("INSERT INTO trips VALUES (1, 'old-route')")
        writer.execute("INSERT INTO trip_day_layouts VALUES (1, 'old-layout')")
        writer.commit()
        writer.execute('BEGIN IMMEDIATE')
        writer.execute("UPDATE trips SET route_json='new-route' WHERE id=1")
        writer.execute("UPDATE trip_day_layouts SET layout_json='new-layout'"
                       ' WHERE trip_id=1')
        reader = sqlite3.connect(path, timeout=0)
        with self.assertRaises(sqlite3.OperationalError):
            reader.execute('BEGIN IMMEDIATE')
        row = reader.execute(
            'SELECT t.route_json, l.layout_json FROM trips t'
            ' LEFT JOIN trip_day_layouts l ON l.trip_id=t.id WHERE t.id=1'
        ).fetchone()
        self.assertEqual(('old-route', 'old-layout'), row,
                         'one statement reads the committed snapshot, unspliced')
        reader.close()
        writer.rollback()
        writer.close()

    def test_export_reads_through_snapshot(self):
        export = re.search(r'private void prepareExport\(.*?\{.*?\n    \}\n', HISTORY, re.S).group(0)
        self.assertIn('ItineraryDayStore.loadSnapshot(store, id)', export)
        self.assertNotIn('ItineraryDayStore.load(store, id)', export)


if __name__ == '__main__':
    unittest.main()
