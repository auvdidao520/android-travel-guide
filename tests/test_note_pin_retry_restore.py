"""Host regression for issue #442: the saved-pins retry succeeded in
the note editor, but rotation rebuilt the page from the original
launch intent and showed 「收藏读取失败，点按重试」 again. Since #812
only the settled outcome flags ride saved state (never the candidate
list): a settled failure stands until retry, a settled success
re-reads the candidates in the notebook.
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
    def test_retry_outcome_saved_without_candidate_list(self):
        save = method(r'protected void onSaveInstanceState\(Bundle out\).*?'
                      r'\n    @Override public void onBackPressed')
        self.assertIn('out.putBoolean("pinsLoadFailed"', save)
        self.assertIn('out.putBoolean("pinsLoaded"', save)
        self.assertNotIn('knownPinIds', save)
        self.assertNotIn('knownPinLabels', save)

    def test_saved_outcome_decides_recreation_read(self):
        self.assertIn('restorePinsOutcome(savedState)', NOTES)
        restore = method(r'private void restorePinsOutcome\(Bundle savedState\).*?'
                         r'\n    /\*\* An import still running')
        self.assertIn('pinsLoadFailed = savedState.getBoolean("pinsLoadFailed")',
                      restore)
        self.assertIn('if (pinsLoadFailed) return;', restore)
        self.assertIn('loadSavedPins()', restore)


if __name__ == '__main__':
    unittest.main()
