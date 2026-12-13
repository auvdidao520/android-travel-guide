"""Host regression for issue #340: the history route map always
started its TextureMapView with null state and fit the whole route on
load, so rotation reset the user's camera. The map state must ride in
the activity's saved state, be handed back on recreation, and the
first draw after restore must not refit. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteMap.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class HistoryMapCameraRestore(unittest.TestCase):
    def test_map_state_saved_and_restored(self):
        self.assertIn('void saveMap(Bundle', MAP)
        self.assertIn('onSaveInstanceState', MAP)
        self.assertNotIn('view.onCreate(null)', MAP,
                         'restored map state must reach the SDK view')
        self.assertRegex(MAP, r'view\.onCreate\(restored')

    def test_first_draw_after_restore_does_not_refit(self):
        self.assertIn('cameraRestoredPending', MAP)
        draw = re.search(r'private void draw\(boolean fit\) \{.*?\n    }',
                         MAP, re.S).group(0)
        self.assertIn('cameraRestoredPending', draw)

    def test_reread_reveals_only_a_freshly_rendered_route(self):
        load = ACTIVITY.split('private void load(Bundle state)', 1)[1].split('private void render()', 1)[0]
        hidden = load.index('map.setVisibility(android.view.View.GONE)')
        shown = load.index('map.setVisibility(View.VISIBLE)')
        self.assertLess(hidden, load.index('return;', hidden))
        self.assertLess(load.index('return;', hidden), load.index('entry = result;'))
        self.assertLess(load.index('entry = result;'), load.index('render(sameVersion);'))
        self.assertLess(load.index('render(sameVersion);'), shown)
        self.assertEqual(1, ACTIVITY.count('map.setVisibility(View.VISIBLE)'))

    def test_reread_preserves_framing_only_for_the_same_version(self):
        self.assertIn('entry != null && result.routeJson.equals(entry.routeJson)', ACTIVITY)
        self.assertIn('map.show(route, roadLegs, labels, sameVersionReload)', ACTIVITY)
        show = MAP.split('void show(ItineraryRoute next,', 1)[1].split('private void selectMode', 1)[0]
        self.assertLess(show.index('if (sameVersionReload) {'), show.index('userMovedCamera = false;'))
        self.assertIn('if (ready && userMovedCamera) cameraRestoredPending = true;', show)

    def test_activity_delegates_map_state(self):
        self.assertIn('new ItineraryRouteMap(this, state)', ACTIVITY)
        save = re.search(r'protected void onSaveInstanceState\(Bundle state\) \{.*?\n    }',
                         ACTIVITY, re.S).group(0)
        self.assertIn('map.saveMap(state)', save)


if __name__ == '__main__':
    unittest.main()
