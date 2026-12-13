"""Issue #771: on the new plan-trip entry (1-3 stops) the places
map already holding one or two plannable points still read the
saved places to supplement, and a failure of that optional read
blocked the planner entirely -- even though the map's own points
were enough to plan. The supplement failure may only block when
the map's own distinct plannable points are below the entry's
minimum (legacy three, or zero on the new entry); otherwise it is
named and planning continues with the map's own points. No place
is invented."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/places'
       / 'PlacesMapActivity.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryActivity.java').read_text(encoding='utf-8')


def open_planner():
    return re.search(r'private void openPlanner\(\) \{.*?\n    \}\n',
                     MAP, re.S).group(0)


class PlacesMapPlannerSupplementFailure(unittest.TestCase):
    def test_minimum_comes_from_planner_entry_not_hardcoded_three(self):
        body = open_planner()
        self.assertIn('plannerMinStops()', body,
                      'the map entry must use the same entry minimum as '
                      'the picker (#771), not assume three')
        self.assertIn('static int plannerMinStops()', ACTIVITY)
        self.assertIn('PlannerEntry.decide(', ACTIVITY)
        self.assertIn('.minStops()', ACTIVITY)

    def test_supplement_failure_blocks_only_below_minimum(self):
        body = open_planner()
        failure = body[body.index('supplementPlaces == null'):]
        self.assertIn('plannableIds(own).size() >= minStops', failure,
                      'enough own points must survive a supplement '
                      'read failure (#771)')
        self.assertIn('无法读取收藏', failure,
                      'the failed supplement is still named, not silent')
        self.assertIn('chooseFrom', failure,
                      'planning continues with the map points')

    def test_three_own_points_still_skip_supplement(self):
        body = open_planner()
        self.assertIn('ItineraryRoute.plannableIds(own).size() >= 3', body)


if __name__ == '__main__':
    unittest.main()
