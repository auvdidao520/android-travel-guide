"""Host regression for issue #713: the history list card shows the
same-day straight-line distance from the saved day layout, but
readDayLayouts read each layout through ItineraryDayStore.load,
which also reads trip_visits. When only the visit table failed,
the whole layout was dropped and the card said 「分天状态未知」
even though the layout itself was readable and the card never
shows visit progress. The card must read layouts through the
layout-only path (loadWithoutVisits, as the history map's
degraded read does); a layout that itself is unreadable still
stays absent and is labelled unknown. Source-contract check,
mirroring test_history_card_day_distance.py; not a runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def read_day_layouts():
    match = re.search(
        r'private static java\.util\.Map<Long, ItineraryDays> readDayLayouts\(.*?\n    \}\n',
        HISTORY, re.S)
    assert match, 'readDayLayouts not found'
    return match.group(0)


class HistoryCardVisitReadFailure(unittest.TestCase):
    def test_card_layout_read_does_not_read_visits(self):
        body = read_day_layouts()
        self.assertIn('ItineraryDayStore.loadWithoutVisits(', body,
                      'card distance must not depend on trip_visits (#713)')
        self.assertNotRegex(body, r'ItineraryDayStore\.load\(',
                            'load() also reads visits; its failure hides '
                            'a readable layout distance (#713)')

    def test_unreadable_layout_still_labelled_unknown(self):
        self.assertIn('站间直线合计 —（分天状态未知', HISTORY)


if __name__ == '__main__':
    unittest.main()
