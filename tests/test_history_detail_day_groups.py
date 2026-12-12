"""Host regression for issue #687: after saving a day layout, the
history detail page still showed the stop chain in original route
order (西湖 → 灵隐寺 → 龙井村) while the day timeline grouped
西湖、龙井村 on day 1 and 灵隐寺 on day 2. The detail only asked
whether a schedule exists; it never loaded the layout.

The detail load must read the saved layout and hand day labels
plus per-day stop names to HistoryDetail, which renders the
grouped chain (behaviour covered by HistoryDetailHostTest).
Source-contract check for the Activity/store wiring.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
DETAIL = (BASE / 'ItineraryDetailActivity.java').read_text(encoding='utf-8')
STORE = (BASE / 'ItineraryDayStore.java').read_text(encoding='utf-8')


class HistoryDetailDayGroups(unittest.TestCase):
    def test_store_exposes_saved_layout(self):
        self.assertIn('static ItineraryDays layout(', STORE,
                      'detail needs the saved layout itself, not '
                      'only hasSchedule (#687)')

    def test_detail_loads_layout_and_passes_groups(self):
        self.assertIn('ItineraryDayStore.layout(', DETAIL,
                      'detail load must read the day layout (#687)')
        self.assertIn('dayLabels', DETAIL)
        self.assertIn('dayStopNames', DETAIL)


if __name__ == '__main__':
    unittest.main()
