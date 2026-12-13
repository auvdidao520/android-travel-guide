"""Host regression for issue #710: the history list card showed its
stop summary in the original route order (西湖 → 灵隐寺 → 龙井村)
while the straight-line total below it already followed the saved
day layout (#463), so one card described two different routes with
no label. The card summary/headline must be built from the same
coherent row layout the distance uses, via HistoryDetail's grouped
card decision (behaviour covered by HistoryDetailHostTest).
Source-contract check for the Activity wiring.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class HistoryCardDaySummary(unittest.TestCase):
    def test_card_summary_uses_day_layout(self):
        self.assertIn('HistoryDetail.cardSummary(', HISTORY,
                      'card summary must group by the saved day '
                      'layout, not the original order (#710)')
        self.assertIn('HistoryDetail.cardHeadline(', HISTORY,
                      'untitled card headline must follow schedule '
                      'order too (#710)')
        self.assertIn('ItineraryDays cardLayout = item.historyLayout;', HISTORY)
        self.assertIn('item.route, cardLayout)', HISTORY)

    def test_card_no_longer_summarises_original_order(self):
        self.assertNotIn('HistoryDetail.routeSummary(item.title, stopNames)',
                         HISTORY,
                         'original-order summary above a day-layout '
                         'distance is the #710 mismatch')
        self.assertNotIn('HistoryDetail.headline(item.title, stopNames)',
                         HISTORY)


if __name__ == '__main__':
    unittest.main()
