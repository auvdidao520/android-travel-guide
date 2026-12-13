"""Issue #837: the travel map was recreated in the background, the
session replaced the first stop A with far-away X, and the reopened
map drew X's route but kept A's manually positioned camera: the
saved userMoved flag was re-applied to whatever route was retained,
with no record of which route the camera belonged to. The saved
camera lock must carry its route identity (stop ids + coordinates,
in order) and only re-apply to that same route;补路 on the same
stops keeps the camera. Source-contract check; the identity rules
are host-tested in TripCameraStateHostTest.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')
STATE = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TripCameraState.java').read_text(encoding='utf-8')


class TripCameraRouteIdentity(unittest.TestCase):
    def test_saved_camera_records_its_route(self):
        save = re.search(r'public void saveMap\(Bundle state\) \{.*?\n    }',
                         PANEL, re.S).group(0)
        self.assertIn('TRIP_CAMERA_ROUTE', save,
                      'camera lock saved with its route identity (#837)')
        self.assertIn('routeKey(trip)', save)

    def test_restore_only_applies_to_same_route(self):
        self.assertIn('TripCameraState.restoredUserMoved(', PANEL)
        self.assertIn('static boolean restoredUserMoved(', STATE)
        self.assertIn('savedRouteKey.equals(currentRouteKey)', STATE)

    def test_route_key_is_stops_in_order(self):
        key = re.search(r'private static String routeKey\(.*?\n    }',
                        PANEL, re.S).group(0)
        self.assertIn('stop.id', key)
        self.assertIn('stop.latitude', key)
        self.assertIn('stop.longitude', key)


if __name__ == '__main__':
    unittest.main()
