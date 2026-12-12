"""Host regression for issue #439: retrying the saved-pins read and
immediately saving the note let the pins callback redraw the editor,
bumping the generation the save completion was bound to. The write
landed but its completion was discarded, leaving the editor busy
forever. The retry must bind to the draft it started from and must
not redraw over a submitted save; the save outcome must bind to the
submitted save itself, not to a redraw generation.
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


class NotePinRetrySaveRace(unittest.TestCase):
    def test_retry_binds_to_draft_and_never_redraws_over_save(self):
        retry = method(r'private void retryPins\(\).*?\n    private void choosePin')
        self.assertIn('final Draft current = draft;', retry,
                      'retry captures the draft it belongs to')
        self.assertIn('draft != current', retry,
                      'a late pins result must not redraw another draft')
        self.assertIn('pendingSave != null', retry,
                      'a submitted save owns the editor until it settles')

    def test_save_outcome_binds_to_submitted_save(self):
        run = method(r'private void runSave\(\).*?\n    private void confirmDelete')
        self.assertIn('pendingSave != pending', run,
                      'completion is accepted for the submitted save itself')
        self.assertNotIn('generation != request', run,
                         'a candidate redraw must not invalidate the save')


if __name__ == '__main__':
    unittest.main()
