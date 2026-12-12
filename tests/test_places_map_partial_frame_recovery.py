"""Issue #593: a partial first draw (1 of 2 markers) framed the single
point and marked the camera positioned, so the successful redraw drew
both markers but never reframed. Only a genuine user view (manual
move, or one restored from saved state) or a complete auto-frame may
suppress reframing; a manual drag/pinch/double-tap claims the camera.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/places'
            / 'PlacesMapActivity.java').read_text(encoding='utf-8')
CAMERA = (ROOT / 'app/src/main/java/com/example/travelguide/places'
          / 'PlacesMapCamera.java').read_text(encoding='utf-8')


class PlacesMapPartialFrameRecovery(unittest.TestCase):
    def test_partial_frame_does_not_claim_camera(self):
        self.assertIn('static final class Framing', CAMERA)
        self.assertIn('framing.moveFor(hasDifferentPoint[0])', ACTIVITY)
        self.assertIn('framing.framed(drawn, names.size(), cameraFailed)',
                      ACTIVITY)
        # The old conflation: any drawn marker marked positioned.
        self.assertNotIn('cameraPositioned = true', ACTIVITY)

    def test_manual_move_claims_camera_and_is_saved(self):
        self.assertIn('setOnMapTouchListener', ACTIVITY)
        self.assertIn('framing.touchAction(event.getActionMasked())', ACTIVITY)
        self.assertIn('framing.doubleTapZoom()', ACTIVITY)
        self.assertIn('state.putBoolean(KEY_CAMERA_POSITIONED, framing.userOwned())',
                      ACTIVITY)


if __name__ == '__main__':
    unittest.main()
