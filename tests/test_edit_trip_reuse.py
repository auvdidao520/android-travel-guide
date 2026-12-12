"""Issue #270: 「回对话修改行程」 launched a blank chat instead of
returning to the conversation that produced the draft.

The button must reuse the existing chat like the bottom tab does:
REORDER_TO_FRONT | SINGLE_TOP, no bare startActivity.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/TravelMapPanel.java').read_text(encoding='utf-8')


class EditTripReuse(unittest.TestCase):
    def test_edit_button_reorders_existing_chat(self):
        block = re.search(r'回对话修改行程.*?\);', PANEL, re.S).group(0)
        self.assertIn('FLAG_ACTIVITY_REORDER_TO_FRONT', block)
        self.assertIn('FLAG_ACTIVITY_SINGLE_TOP', block)


if __name__ == '__main__':
    unittest.main()
