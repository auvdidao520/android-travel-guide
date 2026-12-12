"""Issue #498: importing pin JSON from the travel-map panel, then
collapsing the panel while the file was still being read, saw the
panel reopen by itself when the import succeeded -- covering the map
the user had just gone back to. Import completion must update the
pins and report the added count, but keep the expand/collapse state
the user last chose while waiting, on success and failure alike.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


def method(pattern, text=PANEL):
    match = re.search(pattern, text, re.S)
    assert match, pattern
    return match.group(0)


class PinImportPanelState(unittest.TestCase):
    def test_import_outcome_keeps_user_panel_state(self):
        apply = method(r'private void applyImportOutcome\(long importId, '
                       r'boolean success, String message\) \{.*?\n    \}')
        self.assertNotIn('togglePins(true)', apply,
                         'import success must not reopen a panel the '
                         'user collapsed while waiting')
        self.assertNotIn('togglePins(false)', apply,
                         'import outcome must not collapse an open panel')
        # The outcome itself still lands: count feedback and a pin
        # refresh on success, import gate released either way.
        self.assertIn('toast(message)', apply)
        self.assertIn('refreshPins()', apply)
        self.assertIn('finishImport(importId)', apply)


if __name__ == '__main__':
    unittest.main()
