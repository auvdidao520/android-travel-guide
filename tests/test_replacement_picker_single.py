"""Host regression guard for issue #360.

Tapping 替换 on stop A and then stop B before the saved-places read
returns used to stack two picker dialogs: both callbacks passed the
route-identity guard, so after choosing in the top (B) dialog the
stale A dialog resurfaced, still tappable but silently inert because
the route had changed. Each pick must supersede the previous one:
only the latest request may show a dialog, and a superseded dialog
is dismissed rather than left looking usable.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class ReplacementPickerSingle(unittest.TestCase):
    def test_only_latest_replacement_request_shows_a_dialog(self):
        body = re.search(r'private void pickReplacement\(int index\) \{.*?'
                         r'\n    private void save\(\)', ACTIVITY, re.S).group(0)
        # A per-request token is taken before the async read...
        self.assertIn('++replacementRequest', body)
        # ...the UI callback drops superseded requests...
        self.assertIn('request != replacementRequest', body)
        # ...and the one live dialog is tracked and dismissed when a
        # newer pick supersedes it, never stacked.
        self.assertIn('replacementPicker', ACTIVITY)
        self.assertIn('replacementPicker.dismiss()', body)
        self.assertIn('replacementPicker = dialog', body)


if __name__ == '__main__':
    unittest.main()
