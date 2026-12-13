"""Host regression for issue #699: tapping the locate crosshair and
then dragging the trip map while the fix was still pending ended
with the late fix pulling the camera back to the current position,
losing the place the user had dragged to. The blue dot must still
update; only the camera move is dropped when the user re-framed
after the request. Tapping the crosshair again re-requests the
move. Ordering rules live in TripCameraState (host-tested there);
this checks the panel wiring. Source-contract check.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


def method(signature):
    start = PANEL.index(signature)
    return PANEL[start:PANEL.index('\n    }', start)]


class LateLocateKeepsUserCamera(unittest.TestCase):
    def test_only_new_requests_reset_the_camera_choice(self):
        # A restart on resume is not a new request (#785).
        self.assertIn('tripCamera.locateRequested();',
                      method('private void locate()'))
        self.assertIn('tripCamera.locateRequested();',
                      method('public void onLocationPermissionResult('))

        self.assertNotIn('tripCamera.locateRequested()',
                         method('private void startLocationIfReady()'))

    def test_recreation_keeps_order_for_the_pending_fix(self):
        save = method('public void saveMap(Bundle state)')
        self.assertIn('boolean locating = pendingLocate.savedPending();', save)
        self.assertIn('state.putBoolean(MOVED_SINCE_LOCATE, locating && '
                      'tripCamera.movedSinceLocate());', save)
        self.assertIn('savedState.getBoolean(MOVED_SINCE_LOCATE)',
                      method('public TravelMapPanel('))

    def test_late_fix_updates_dot_but_not_reframed_camera(self):
        start = PANEL.index('private void startLocationIfReady()')
        body = PANEL[start:PANEL.index('private Bitmap locationDot()',
                                       start)]
        # The dot always updates...
        self.assertIn('locationMarker.replace(next);', body)
        # ...the camera moves only when nothing claimed it since
        # the user asked to be located.
        self.assertIn('tripCamera.movedSinceLocate()', body)
        self.assertLess(body.index('locationMarker.replace(next);'),
                        body.index('tripCamera.movedSinceLocate()'))
        self.assertLess(body.index('tripCamera.movedSinceLocate()'),
                        body.index('animateCamera'))


if __name__ == '__main__':
    unittest.main()
