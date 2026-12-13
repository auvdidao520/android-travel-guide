"""Host regression for issue #713: the history list card shows the
same-day straight-line distance from the saved day layout, but
the old read relied on trip_visits. If only the visit table
fails, the history list must still read its saved layout and show
the same-day distance. Store-level source contract plus the
Android SQLite fixture in ItineraryHistoryCheck.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'DeviceItineraryStore.java').read_text(encoding='utf-8')


class HistoryCardVisitReadFailure(unittest.TestCase):
    def test_card_layout_read_does_not_read_visits(self):
        body = re.search(r'private List<Entry> queryHistory\(.*?\n    }', STORE, re.S)
        self.assertIsNotNone(body)
        self.assertIn('l.layout_json', body.group())
        self.assertNotRegex(body.group(), r'trip_visits|ItineraryVisitRows|loadSnapshot|ItineraryDayStore\.load',
                            'card distance must not depend on visit progress (#713)')

    def test_unreadable_layout_still_labelled_unknown(self):
        self.assertIn('站间直线合计 —（分天状态未知', HISTORY)


if __name__ == '__main__':
    unittest.main()
