"""Issue #637: rotation restored the history map's local camera,
but the manual-framing flag was not saved with it, so the first
road result after recreation framed the whole route and yanked
the restored view away. The same query without rotation only
draws the line (#425).

The user-moved state must ride in the saved state next to the
camera and mode, be restored on recreation, and survive the
first show() of the recreated page (a fresh route object for the
same trip); switching to a different trip still resets it, and a
first open still frames the whole route. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteMap.java').read_text(encoding='utf-8')


class HistoryMapRestoredCameraRoad(unittest.TestCase):
    def test_user_moved_saved_with_map_state(self):
        save = re.search(r'void saveMap\(Bundle state\) \{.*?\n    \}\n',
                         MAP, re.S).group(0)
        self.assertIn('userMovedCamera', save)

    def test_user_moved_restored_on_recreation(self):
        self.assertRegex(MAP, r'userMovedCamera\s*=\s*savedState')
        self.assertIn('fitOnFirstRoad(first, userMovedCamera)', MAP)

    def test_first_show_after_recreation_keeps_restored_flag(self):
        show = re.search(r'void show\(ItineraryRoute next.*?\n    \}\n',
                         MAP, re.S).group(0)
        self.assertNotIn('if (route != next) userMovedCamera = false;', show,
                         'first show of the recreated page must not '
                         'clear the restored manual framing')
        self.assertIn('route != null && route != next', show)


if __name__ == '__main__':
    unittest.main()
