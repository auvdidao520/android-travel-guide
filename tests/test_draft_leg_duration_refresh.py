"""Issue #706: editing an unsaved chat draft on the map, querying a
leg's walk/drive times filled the query card but the timeline leg
stayed "步行 — · 驾车 —" and never showed 查询中 either. The road
listener cached the results yet only re-rendered when a history
entry was loaded; a draft holds only the route, so its timeline
never refreshed. The same stops from history refreshed fine.

The listener must re-render whenever a route is on screen, draft
or history, keeping the existing leg-identity cache checks.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ROUTE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         '/ItineraryRouteActivity.java').read_text(encoding='utf-8')


class DraftLegDurationRefresh(unittest.TestCase):
    def test_listener_rerenders_for_draft_route(self):
        self.assertNotIn('if (route != null && entry != null) render();',
                         ROUTE,
                         'draft (route without history entry) must '
                         'also re-render leg durations (#706)')
        self.assertGreaterEqual(
            ROUTE.count('if (route != null) render();'), 2,
            'both query-start and road-result callbacks re-render '
            'whenever a route is shown (#706)')


if __name__ == '__main__':
    unittest.main()
