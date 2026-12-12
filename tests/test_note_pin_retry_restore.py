"""Host regression for issue #442: the saved-pins retry succeeded in
the note editor, but rotation rebuilt the page from the original
launch intent and showed 「收藏读取失败，点按重试」 again — no read
had even run. The retry outcome (candidates plus failure flag) must
ride in saved state and win over the launch intent on recreation,
without touching the draft.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


def method(pattern):
    match = re.search(pattern, NOTES, re.S)
    assert match, pattern
    return match.group(0)


class NotePinRetryRestore(unittest.TestCase):
    def test_retry_outcome_saved_with_editor_state(self):
        save = method(r'protected void onSaveInstanceState\(Bundle out\).*?'
                      r'\n    @Override public void onBackPressed')
        self.assertIn('out.putBoolean("pinsLoadFailed"', save)
        self.assertIn('out.putStringArrayList("knownPinIds"', save)
        self.assertIn('out.putStringArrayList("knownPinLabels"', save)

    def test_saved_outcome_wins_over_launch_intent(self):
        self.assertIn('restorePins(savedState)', NOTES,
                      'recreation restores the pins outcome, not the intent')
        restore = method(r'private void restorePins\(Bundle savedState\).*?'
                         r'\n    private void showList')
        self.assertIn('knownPins.clear()', restore)
        self.assertIn('pinsLoadFailed = savedState.getBoolean("pinsLoadFailed")',
                      restore)


if __name__ == '__main__':
    unittest.main()
