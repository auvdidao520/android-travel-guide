"""Host regression for issue #346: on the history route map, manually
zooming to one area and then switching 步行/驾车 pulled the camera back
to the whole trip even when neither mode had any drawn road -- the
stops and polylines did not change, only the mode did. Switching mode
on the same trip must redraw without fitting; the first show / map
load may still frame the whole trip. This checks the draw(fit)
wiring in ItineraryRouteMap; it is not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

SOURCE = Path(__file__).resolve().parents[1] / (
    'app/src/main/java/com/example/travelguide/itinerary/ItineraryRouteMap.java')
JAVA = SOURCE.read_text(encoding='utf-8')


def method(pattern):
    match = re.search(pattern + r'.*?\n    }', JAVA, re.S)
    assert match, f'ItineraryRouteMap must define {pattern}'
    return match.group(0)


class ModeSwitchCamera(unittest.TestCase):
    def test_mode_switch_redraws_without_fitting(self):
        select = method(r'private void selectMode\(RouteEstimate\.Mode next\)')
        self.assertIn('draw(false)', select,
                      'switching mode must preserve the user camera')
        self.assertNotIn('draw(true)', select,
                         'switching mode must not refit the whole trip')

    def test_first_show_and_load_still_frame_trip(self):
        show = method(r'void show\(ItineraryRoute next,')
        # #834: a new trip resets the gesture, but refreshed day labels
        # on the same route must not recenter a manually moved camera.
        # #857: the switch test is by route content, so saving the
        # order already shown (fresh object, same JSON) keeps the
        # manual camera; different content still resets it.
        self.assertIn('route != null && route != next', show)
        self.assertIn('!route.toJson().equals(next.toJson())) userMovedCamera = false;', show)
        self.assertLess(show.index('userMovedCamera = false;'), show.index('draw(!userMovedCamera)'))
        self.assertIn('draw(true);', JAVA.split('setOnMapLoadedListener')[1],
                      'map load may frame the whole route')


if __name__ == '__main__':
    unittest.main()
