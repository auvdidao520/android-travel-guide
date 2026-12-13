"""Host regression for issue #200: history pages order by the trip's own
created_at (the date the card badge shows), not by insertion id.

An imported trip keeps its original createdAt, so importing 60 October
trips after saving a December one must not push December off the first
page into 「加载更早行程」. The WHERE/ORDER fragments are extracted verbatim
from DeviceItineraryStore and run against a real SQLite table; this is
not an Android runtime test.
"""
from pathlib import Path
import re
import sqlite3
import unittest

SOURCE = Path(__file__).resolve().parents[1] / (
    'app/src/main/java/com/example/travelguide/itinerary/DeviceItineraryStore.java')
JAVA = SOURCE.read_text(encoding='utf-8')


def constant(name):
    match = re.search(rf'{name}\s*=\s*"([^"]*)"', JAVA)
    assert match, f'DeviceItineraryStore must define {name} for history paging'
    return match.group(1)


ORDER = constant('HISTORY_ORDER')
OLDER_THAN = constant('OLDER_THAN_CURSOR')
LOADED_FROM = constant('LOADED_FROM_CURSOR')
PAGE_SIZE = 60
OCTOBER = 1_760_000_000_000
DECEMBER = 1_765_000_000_000


class HistoryOrder(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.execute(
            'CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,'
            ' title TEXT NOT NULL, created_at INTEGER NOT NULL)')

    def tearDown(self):
        self.db.close()

    def add(self, title, created_at):
        return self.db.execute(
            'INSERT INTO trips (title, created_at) VALUES (?, ?)',
            (title, created_at)).lastrowid

    def page(self, where=None, args=(), limit=PAGE_SIZE):
        sql = f'SELECT id, created_at FROM trips'
        if where:
            sql += f' WHERE {where}'
        sql += f' ORDER BY {ORDER} LIMIT {limit}'
        return self.db.execute(sql, args).fetchall()

    @staticmethod
    def cursor(row):
        # (created_at, created_at, id): the composite cursor both fragments take.
        return (row[1], row[1], row[0])

    def test_imported_old_trips_do_not_evict_recent_from_first_page(self):
        december = self.add('december', DECEMBER)
        october = [self.add(f'october {i}', OCTOBER + i) for i in range(60)]
        first = self.page()
        self.assertEqual(PAGE_SIZE, len(first))
        self.assertEqual(december, first[0][0],
                         'newest original date heads the first page')
        self.assertEqual([row[1] for row in first],
                         sorted((row[1] for row in first), reverse=True))
        older = self.page(OLDER_THAN, self.cursor(first[-1]))
        self.assertEqual([october[0]], [row[0] for row in older],
                         '「加载更早」 holds only the oldest October trip')
        seen = [row[0] for row in first + older]
        self.assertEqual(61, len(seen))
        self.assertEqual(61, len(set(seen)), 'no duplicates across pages')

    def test_same_timestamp_ties_break_by_id_without_gaps(self):
        ids = [self.add(f'tie {i}', OCTOBER) for i in range(5)]
        first = self.page(limit=2)
        second = self.page(OLDER_THAN, self.cursor(first[-1]), limit=2)
        third = self.page(OLDER_THAN, self.cursor(second[-1]), limit=2)
        self.assertEqual(list(reversed(ids)),
                         [row[0] for row in first + second + third])

    def test_loaded_interval_refresh_keeps_anchor_and_newer_only(self):
        december = self.add('december', DECEMBER)
        for i in range(60):
            self.add(f'october {i}', OCTOBER + i)
        first = self.page()
        anchor = first[-1]
        loaded = self.page(LOADED_FROM, self.cursor(anchor), limit=10_000)
        self.assertEqual([row[0] for row in first], [row[0] for row in loaded],
                         'refresh re-reads exactly the loaded interval (#149)')
        newer = self.add('newer save', DECEMBER + 1)
        september = self.add('imported september', OCTOBER - 1)
        loaded = self.page(LOADED_FROM, self.cursor(anchor), limit=10_000)
        self.assertEqual(newer, loaded[0][0], 'a save meanwhile joins the interval')
        self.assertEqual(december, loaded[1][0])
        self.assertEqual(anchor[0], loaded[-1][0], 'oldest loaded trip is kept')
        self.assertNotIn(september, [row[0] for row in loaded],
                         'an older import stays behind 「加载更早」')
        older = self.page(OLDER_THAN, self.cursor(anchor))
        self.assertEqual(september, older[-1][0],
                         'the older import is still reachable by paging')


class ImportRefresh(unittest.TestCase):
    def test_import_reloads_first_page_in_date_order(self):
        # Refreshing from the loaded-interval anchor would hide a just
        # imported trip older than everything shown (even when the whole
        # history fits one page) behind 「加载更早」; an import instead
        # reloads the date-ordered first page.
        activity = (SOURCE.parent / 'ItineraryHistoryActivity.java').read_text(
            encoding='utf-8')
        finish = re.search(r'private void deliverTransfer\(.*?\n    }',
                           activity, re.S).group(0)
        self.assertIn('shown = null;', finish)
        self.assertLess(finish.index('shown = null;'), finish.index('refresh()'))


class LoadedRangeSurvivesRecreation(unittest.TestCase):
    """Issue #239: history loaded to the 61st trip, then rotation shrank
    the list back to the first 60 because the loaded-range boundary lived
    only in the old activity instance. The boundary (oldest loaded trip's
    id + created_at, the same composite cursor #149 refreshes from) must
    ride in saved state and seed the recreated page's first refresh; the
    interval query itself already keeps exactly that range (see
    test_loaded_interval_refresh_keeps_anchor_and_newer_only)."""

    def activity(self):
        return (SOURCE.parent / 'ItineraryHistoryActivity.java').read_text(
            encoding='utf-8')

    def test_boundary_saved_and_restored(self):
        activity = self.activity()
        save = re.search(r'protected void onSaveInstanceState\(.*?\n    }',
                         activity, re.S).group(0)
        self.assertIn('LOADED_OLDEST_ID', save)
        self.assertIn('LOADED_OLDEST_CREATED_AT', save)
        create = re.search(r'protected void onCreate\(.*?\n    }',
                           activity, re.S).group(0)
        self.assertIn('LOADED_OLDEST_ID', create)
        self.assertIn('LOADED_OLDEST_CREATED_AT', create)

    def test_first_refresh_uses_restored_boundary(self):
        activity = self.activity()
        refresh = re.search(r'private void refresh\(\).*?\n    }',
                            activity, re.S).group(0)
        # No rows loaded yet in the new instance: the restored boundary
        # still selects the whole loaded interval, not list()'s page.
        self.assertIn('restoredOldestId', refresh)
        self.assertIn('listHistoryFrom(boundaryId, boundaryCreatedAt)', refresh)
        # An import still reloads page one (#200): it clears the restored
        # boundary together with the loaded rows.
        finish = re.search(r'private void deliverTransfer\(.*?\n    }',
                           activity, re.S).group(0)
        self.assertIn('restoredOldestId = -1;', finish)


class LegacyAccountPaging(unittest.TestCase):
    """Issue #351: legacy account history stopped at the newest 60
    with no way to reach the 61st, though it still sat in the old
    account database. It needs the same cursor paging as guest
    history, scoped to the active account only."""

    def account_store(self):
        return (SOURCE.parents[1] / 'accounts' / 'AccountStore.java').read_text(
            encoding='utf-8')

    def activity(self):
        return (SOURCE.parent / 'ItineraryHistoryActivity.java').read_text(
            encoding='utf-8')

    def test_legacy_queries_page_by_id_cursor_scoped_to_active_account(self):
        store = self.account_store()
        match = re.search(r'LEGACY_SELECT\s*=\s*"([^"]+)"', store)
        self.assertIsNotNone(match, 'AccountStore must define LEGACY_SELECT')
        select = match.group(1)
        self.assertIn('active_session', select,
                      'legacy paging must stay inside the active account')
        for method in ('listItinerariesBefore', 'listItinerariesFrom',
                       'countItineraries'):
            self.assertIn(method, store)
        # Run the extracted select against a real SQLite fixture:
        # 61 rows for the active account, plus another account's rows
        # that must never leak into any page.
        import sqlite3
        db = sqlite3.connect(':memory:')
        db.execute('CREATE TABLE active_session (slot INTEGER PRIMARY KEY,'
                   ' account_id INTEGER)')
        db.execute('INSERT INTO active_session VALUES (1, 7)')
        db.execute('CREATE TABLE itinerary_history (id INTEGER PRIMARY KEY'
                   ' AUTOINCREMENT, account_id INTEGER, title TEXT,'
                   ' preferences TEXT, snapshot TEXT, is_demo INTEGER,'
                   ' created_at INTEGER)')
        for i in range(61):
            db.execute('INSERT INTO itinerary_history'
                       ' (account_id, title, preferences, snapshot, is_demo,'
                       ' created_at) VALUES (7, ?, ?, ?, 0, ?)',
                       (f'trip {i}', 'p', 's', OCTOBER + i))
        for i in range(3):
            db.execute('INSERT INTO itinerary_history'
                       ' (account_id, title, preferences, snapshot, is_demo,'
                       ' created_at) VALUES (8, ?, ?, ?, 0, ?)',
                       (f'other {i}', 'p', 's', OCTOBER + i))
        first = db.execute(select + ' ORDER BY id DESC LIMIT 60').fetchall()
        self.assertEqual(60, len(first))
        older = db.execute(select + ' AND id<? ORDER BY id DESC LIMIT 60',
                           (first[-1][0],)).fetchall()
        self.assertEqual(1, len(older), 'the 61st legacy trip is reachable')
        self.assertEqual('trip 0', older[0][1])
        loaded = db.execute(select + ' AND id>=? ORDER BY id DESC',
                            (older[0][0],)).fetchall()
        self.assertEqual(61, len(loaded),
                         'refresh re-reads the whole expanded interval')
        self.assertTrue(all(not row[1].startswith('other') for row in loaded),
                        'paging never crosses accounts')

    def test_history_page_offers_older_for_legacy_too(self):
        activity = self.activity()
        self.assertNotIn('if (!legacy && total > entries.size())', activity,
                         '「加载更早」 must not be guest-only')
        load_older = re.search(r'private void loadOlder\(\).*?\n    }',
                               activity, re.S).group(0)
        self.assertNotIn('if (legacy ||', load_older)
        self.assertIn('listItinerariesBefore', load_older)


if __name__ == '__main__':
    unittest.main()
