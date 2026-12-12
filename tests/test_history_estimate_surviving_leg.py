"""Issue #568: replacing an unrelated stop cleared every in-flight
road query in the estimate panel, while the history timeline kept
its 查询中 marker for the unchanged leg forever. The panel must
retain queries for surviving directed legs (same endpoints), cancel
only dropped ones, and the timeline querying marks must prune to
the legs still on offer."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         / 'ItineraryEstimatePanel.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class HistoryEstimateSurvivingLeg(unittest.TestCase):
    def test_show_retains_surviving_leg_queries(self):
        body = re.search(r'void show\(ItineraryRoute next.*?\n    private void refreshCard',
                         PANEL, re.S).group(0)
        self.assertIn('estimate.retainLegs(legs)', body)
        self.assertNotIn('clearEstimate()', body)

    def test_timeline_querying_marks_prune_to_current_legs(self):
        self.assertIn('queryingLegs.retainAll(', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
