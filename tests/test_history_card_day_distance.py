"""Host regression for issue #463: the history card summed
straight-line distance over the original route adjacency even when
a saved day layout reordered stops across days, counting cross-day
legs that do not exist. The card must sum the same-day legs of the
saved layout (RouteEstimate.straightTotal), and when the layout
state is unknown it must say so instead of defaulting to the
original order. Source-contract check; the arithmetic itself is
covered by RouteEstimateHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class HistoryCardDayDistance(unittest.TestCase):
    def test_card_does_not_sum_original_adjacency(self):
        self.assertNotIn('item.route.stops().get(leg + 1)', HISTORY,
                         'card must not sum original-order neighbours')
        self.assertIn('RouteEstimate.straightTotal(', HISTORY)

    def test_unknown_layout_is_labelled_not_defaulted(self):
        self.assertIn('站间直线合计 —（分天状态未知', HISTORY)


if __name__ == '__main__':
    unittest.main()
