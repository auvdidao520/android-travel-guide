"""Issue #594: the Android SDK callback never handed the requested
endpoints to candidate selection, so a first candidate whose valid
polyline ended kilometres short of the destination beat a complete
later candidate. Selection must judge endpoint coverage (with the
same road-snap tolerance as the Node lookup, #562)."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SEARCH = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
          / 'AmapRoadSearch.java').read_text(encoding='utf-8')
ESTIMATE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'RouteEstimate.java').read_text(encoding='utf-8')


class AndroidRouteEndpointCoverage(unittest.TestCase):
    def test_callback_passes_requested_endpoints(self):
        self.assertIn('new Listener(callback, mode, from, to)', SEARCH)
        self.assertEqual(2, SEARCH.count('providerResult('))
        self.assertIn('WalkStep::getPolyline, Listener::point), from, to)',
                      SEARCH)
        self.assertIn('DriveStepV2::getPolyline, Listener::point), from, to)',
                      SEARCH)

    def test_selection_judges_endpoint_coverage(self):
        self.assertIn('MAX_ENDPOINT_OFFSET_M = 1_000', ESTIMATE)
        self.assertIn('reachesEndpoints(lines, from, to)', ESTIMATE)


if __name__ == '__main__':
    unittest.main()
