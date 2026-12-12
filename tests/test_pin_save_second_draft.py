"""Issue #570: after rotation during pin A's save, the new panel let
the user start pin B, and A's late success then unconditionally
cleared the current form's cached draft (and reset B's saving flag).
A new pin must be explicitly blocked while a save is in flight, and
an outcome may only clear the draft of its own operation."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         / 'TravelMapPanel.java').read_text(encoding='utf-8')


class PinSaveSecondDraft(unittest.TestCase):
    def test_add_pin_blocked_while_save_in_flight(self):
        body = re.search(r'private void addPin\(LatLng position\) \{.*?\n        LinearLayout form',
                         PANEL, re.S).group(0)
        self.assertIn('TravelPinStatus.anyPinSaveRunning()', body)
        self.assertIn('正在保存', body)

    def test_outcome_only_clears_its_own_draft(self):
        body = re.search(r'private void consumePinSaveOutcome\(\) \{.*?\n    /\*\*',
                         PANEL, re.S).group(0)
        self.assertIn('outcome.id == pinSaveId', body)


if __name__ == '__main__':
    unittest.main()
