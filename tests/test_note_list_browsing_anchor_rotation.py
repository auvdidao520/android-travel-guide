"""Host regression for issue #657: scrolling the travel-notes list
to old notes without opening one, then rotating, always returned to
the list top. Only the tap-to-open path captured an anchor;
onSaveInstanceState merely persisted whatever anchor already
existed (none while browsing), and the dynamic ScrollView has no
stable id for Android's automatic view-state saving.

Saving state while browsing the rendered list must capture the
currently visible row as the anchor, so the recreated list restores
that neighbourhood. An editor-open anchor (opened note) and a
not-yet-rendered list keep their existing anchor untouched.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


def method(name):
    start = NOTES.index(f'void {name}(')
    end = NOTES.index('\n    }', start)
    return NOTES[start:end]


class NoteListBrowsingAnchorRotation(unittest.TestCase):
    def test_save_state_captures_visible_row_before_persisting(self):
        save = NOTES[NOTES.index('protected void onSaveInstanceState(')
                     if 'protected void onSaveInstanceState(' in NOTES
                     else NOTES.index('void onSaveInstanceState('):]
        save = save[:save.index('\n    }')]
        self.assertIn('captureVisibleListAnchor();', save,
                      'browsing position must be captured at save '
                      'time, not only when a note is opened (#657)')
        self.assertLess(save.index('captureVisibleListAnchor();'),
                        save.index('out.putString("listAnchorId"'))

    def test_capture_only_while_browsing_rendered_list(self):
        capture = method('captureVisibleListAnchor')
        self.assertIn('draft != null', capture,
                      'editor open: the opened-note anchor stands')
        self.assertIn('listAnchor.isActive()', capture,
                      'an existing anchor is never overwritten')
        self.assertIn('noteRowViews.isEmpty()', capture,
                      'list not rendered yet: nothing to capture')
        self.assertIn('scroll.getScrollY()', capture)
        self.assertIn('NoteListAnchor.visibleIndex(', capture)


if __name__ == '__main__':
    unittest.main()
