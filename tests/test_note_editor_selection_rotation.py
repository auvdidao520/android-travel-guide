"""Issue #822: rotating while editing a long note kept the text but
lost the body selection, the editing focus and the reading
position -- the page rebuilt the body field from the draft text
alone and scrolled back to the top. The editor's selection (title
and body), which field held focus, and the scroll offset must ride
the saved state and be re-applied once to the rebuilt editor,
clamped to the restored text.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
            '/TravelNotesActivity.java').read_text(encoding='utf-8')


class NoteEditorSelectionRotation(unittest.TestCase):
    def test_save_captures_selection_focus_and_scroll(self):
        body = re.search(r'onSaveInstanceState\(Bundle out\) \{(.*?)\n    \}',
                         ACTIVITY, re.S)
        self.assertIsNotNone(body)
        for key in ('editorBodySelectionStart', 'editorBodySelectionEnd',
                    'editorTitleSelectionStart', 'editorFocusedField',
                    'editorScrollY'):
            self.assertIn(key, body.group(1),
                          f'saved state must carry {key}')

    def test_restore_applies_clamped_selection_focus_scroll(self):
        self.assertIn('EditorSelection.clamp(', ACTIVITY)
        self.assertIn('setSelection(', ACTIVITY)
        self.assertIn('requestFocus()', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
