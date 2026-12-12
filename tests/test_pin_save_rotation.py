"""Host regression for issue #440: a map pin was submitted, rotation
recreated the panel before the write settled, and a storage failure
then vanished with the old editor — form, name, note and failure
notice all lost. Submitted is not abandoned: the form stays in saved
state marked as saving, the outcome is retained for the successor
panel, success clears it exactly once, and failure reopens the same
form with a retry notice.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')
STATUS = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
          'TravelPinStatus.java').read_text(encoding='utf-8')


def method(pattern, text=PANEL):
    match = re.search(pattern, text, re.S)
    assert match, pattern
    return match.group(0)


class PinSaveRotation(unittest.TestCase):
    def test_submitted_form_rides_in_saved_state_as_saving(self):
        save = method(r'public void saveMap\(Bundle state\).*?\n    public void lowMemoryMap')
        self.assertIn('PIN_SAVING', save)
        self.assertIn('PIN_DRAFT_NAME', save,
                      'the submitted name/note stay recoverable')
        add = method(r'private void addPin\(LatLng position\).*?\n    private void choosePinFile')
        self.assertNotIn('clearPinDraft();\n                pinIo.execute', add,
                         'submitting must not erase the only copy of the form')
        self.assertIn('pinSaving = true', add)

    def test_outcome_retained_for_successor_panel(self):
        self.assertIn('postPinSaveOutcome', STATUS)
        self.assertIn('consumePinSaveOutcome', STATUS)
        self.assertIn('pinSaveStarted', STATUS)
        consume = method(r'private void consumePinSaveOutcome\(\).*?'
                         r'\n    private void applyImportOutcome|'
                         r'private void consumePinSaveOutcome\(\).*?\n    /\*\* Translucent')
        self.assertIn('clearPinDraft()', consume,
                      'success clears the submitted form exactly once')
        self.assertIn('addPinEditor(', consume,
                      'failure reopens the submitted form for retry')
        self.assertIn('保存失败，请重试', consume)


if __name__ == '__main__':
    unittest.main()
