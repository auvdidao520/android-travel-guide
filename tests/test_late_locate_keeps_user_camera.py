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
    def test_request_snapshots_camera_claims(self):
        # The snapshot is taken when the user asks, so a drag while
        # the fix (or the map) is still pending counts as re-framing.
        self.assertIn('locateClaim = tripCamera.claimSequence();',
                      method('private void locate()'))
        self.assertIn('locateClaim = tripCamera.claimSequence();',
                      method('public void onLocationPermissionResult('))

    def test_late_fix_updates_dot_but_not_reframed_camera(self):
        start = PANEL.index('private void startLocationIfReady()')
        body = PANEL[start:PANEL.index('private Bitmap locationDot()',
                                       start)]
        # The dot always updates...
        self.assertIn('locationMarker.replace(next);', body)
        # ...the camera moves only when nothing claimed it since
        # the request snapshot.
        self.assertIn('tripCamera.claimedSince(locateClaim)', body)
        self.assertLess(body.index('locationMarker.replace(next);'),
                        body.index('tripCamera.claimedSince(locateClaim)'))
        self.assertLess(body.index('tripCamera.claimedSince(locateClaim)'),
                        body.index('animateCamera'))


if __name__ == '__main__':
    unittest.main()
