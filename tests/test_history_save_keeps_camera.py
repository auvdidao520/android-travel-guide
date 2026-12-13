"""Issue #857: in the history map the user reordered stops, dragged
to a local view, then tapped 「保存顺序和地点」. Saving wrote exactly
the stops already on screen, but the read-back parsed a fresh route
object and the map judged "switched trip" by object reference, so
the manual camera was cleared and the view jumped back to the whole
route. Same route content must keep the manual framing; a genuinely
different route still frames afresh.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
       '/ItineraryRouteMap.java').read_text(encoding='utf-8')


class HistorySaveKeepsCamera(unittest.TestCase):
    def test_same_content_is_not_a_trip_switch(self):
        self.assertIn('route.toJson().equals(next.toJson())', MAP)
        self.assertNotIn(
            'else if (route != null && route != next) userMovedCamera = false;',
            MAP)

    def test_different_route_still_reframes(self):
        # Clearing the manual flag remains for a real switch.
        self.assertIn('userMovedCamera = false;', MAP)


if __name__ == '__main__':
    unittest.main()
