"""Issue #814: a saved place kept the search day's opening hours as
if they were permanent. PoiSearch preferred opentimeToday over the
weekly table and dropped the date, and PlaceStore ignored a re-save
of the same POI, so re-searching and saving again never refreshed
the stale value. The weekly table must win; a today-only value must
carry its query date; re-saving the same network POI must refresh
the stored row.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = ROOT / 'app/src/main/java/com/example/travelguide/places'
POI = (PLACES / 'PoiSearch.java').read_text(encoding='utf-8')
STORE = (PLACES / 'PlaceStore.java').read_text(encoding='utf-8')


class OpeningHoursFreshness(unittest.TestCase):
    def test_search_resolves_hours_through_freshness_rule(self):
        self.assertIn('OpeningHours.resolve(', POI)
        self.assertIn('getOpentimeWeek()', POI)
        self.assertIn('getOpentimeToday()', POI)
        # The old today-first pick is what froze one day's hours.
        self.assertNotIn('first(clean(business.getOpentimeToday())', POI)

    def test_resave_refreshes_existing_network_place(self):
        body = re.search(r'private boolean insert\(.*?\n    \}', STORE, re.S)
        self.assertIsNotNone(body)
        self.assertIn('db.update(', body.group(0),
                      're-saving the same POI must refresh its row, '
                      'not be ignored on conflict')
        self.assertIn('CONFLICT_IGNORE', body.group(0))


if __name__ == '__main__':
    unittest.main()
