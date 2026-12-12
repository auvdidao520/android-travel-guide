"""Host regression for issue #337: the add-pin editor's position and
typed name/note lived only in the dialog closure, so rotation dropped
the whole draft. The draft must ride in saved state and reopen the
editor after recreation; cancelling or submitting clears it so it is
never resurrected or auto-saved. Source-contract check, not Android.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


def method(pattern):
    match = re.search(pattern, PANEL, re.S)
    assert match, pattern
    return match.group(0)


class PinDraftRestore(unittest.TestCase):
    def test_draft_saved_in_map_state(self):
        save = method(r'public void saveMap\(Bundle state\) \{.*?\n    }')
        for key in ('PIN_DRAFT_LAT', 'PIN_DRAFT_LNG',
                    'PIN_DRAFT_NAME', 'PIN_DRAFT_NOTE'):
            self.assertIn(key, save)

    def test_draft_restored_and_editor_reopened(self):
        self.assertIn('PIN_DRAFT_LAT', PANEL.split('public void saveMap')[0],
                      'constructor must read the restored draft')
        self.assertRegex(PANEL, r'pinDraft(Name|Note|Lat)')

    def test_typing_updates_draft_and_cancel_clears_it(self):
        add = method(r'private void addPin\(LatLng position\).*?\n    private void choosePinFile')
        self.assertIn('addTextChangedListener', add,
                      'typed text must reach the saved draft before rotation')
        self.assertIn('clearPinDraft', add,
                      'cancel/submit must clear the draft')


if __name__ == '__main__':
    unittest.main()
