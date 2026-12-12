"""Issue #489: viewing an older note and returning restarted the
list at the top. Opening must capture the note's list place and the
rebuilt list must scroll back to it; the detail still opens at top."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/TravelNotesActivity.java').read_text(encoding='utf-8')


class NoteListAnchorWiring(unittest.TestCase):
    def test_open_captures_and_list_restores(self):
        self.assertIn('if (draft == null) captureListAnchor(id);', NOTES)
        self.assertIn('restoreListAnchor();', NOTES)
        self.assertIn('listAnchor.resolveIndex(noteRowIds)', NOTES)

    def test_anchor_rides_in_saved_state(self):
        self.assertIn('out.putString("listAnchorId", listAnchor.noteId);', NOTES)
        self.assertIn('NoteListAnchor.restore(', NOTES)

    def test_detail_still_opens_from_top(self):
        block = re.search(r'private void openNote\(String id\) \{(.*?)\n    private void startDraft', NOTES, re.S).group(1)
        self.assertIn('scroll.post(() -> scroll.scrollTo(0, 0));', block)


if __name__ == '__main__':
    unittest.main()
