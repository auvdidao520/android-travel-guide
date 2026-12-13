"""Host regression for issue #700: on an editable history route,
tapping 替换 and then 路线 before the saved-places read returned
opened the directions chooser, and the late replacement picker
then stacked on top of it. #360 already lets a newer 替换
supersede an older one; opening directions must supersede a
pending (or open) replacement picker the same way, so the two
mutually exclusive choosers never stack. Source-contract check.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class DirectionsSupersedesReplacement(unittest.TestCase):
    def test_choose_directions_cancels_pending_replacement(self):
        start = ACTIVITY.index('private void chooseDirections(')
        body = ACTIVITY[start:ACTIVITY.index(
            'private void openDirections(', start)]
        # Bumping the request token makes the late saved-places
        # callback drop its picker instead of showing it (#360
        # guard), and an already-open picker is dismissed.
        self.assertIn('replacementRequest++;', body)
        self.assertIn('replacementPicker.dismiss()', body)
        self.assertLess(body.index('replacementRequest++;'),
                        body.index('用高德规划路线'),
                        'supersede before the directions dialog shows')


if __name__ == '__main__':
    unittest.main()
