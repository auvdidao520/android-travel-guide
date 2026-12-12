"""Host regression for issue #612: with only the legacy text
planner configured, a saved place whose stored name spans two
lines passed picker selection (its route stop carries the
normalized one-line name, #219/#472) but sending rebuilt the
text request from the raw multi-line display name, which
OvsaClient.Poi rejects -- reported as a missing original id
although id and coordinates were complete. The text entry must
submit the selected route stop's normalized name under the
original id, and a genuinely unusable name/id must say so.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')
PLACE = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'Place.java').read_text(encoding='utf-8')


class TextPlannerMultilineName(unittest.TestCase):
    def request_plan(self):
        start = ACTIVITY.index('private void requestPlan(')
        nxt = ACTIVITY.index('private void resumeDraftReceipt(', start)
        return ACTIVITY[start:nxt]

    def test_text_entry_uses_normalized_route_name(self):
        plan = self.request_plan()
        self.assertNotIn(
            'new OvsaClient.Poi(originalIds.get(i), places.get(i))', plan,
            'raw multi-line display name must not reach the text entry')
        self.assertIn('stop.name', plan,
                      'normalized route-stop name feeds the text request')
        self.assertIn('stop.id.equals(originalIds.get(i))', plan,
                      'matched by, and submitted under, the original id')
        # The normalization itself stays the shared one (#472).
        self.assertIn('routeName(name)', PLACE)

    def test_unusable_selection_names_the_real_problem(self):
        plan = self.request_plan()
        self.assertIn('所选地点名称或原始标识不可用，请重新选择。', plan)
        self.assertNotIn('所选地点缺少原始标识', plan)


if __name__ == '__main__':
    unittest.main()
