"""Issue #704: viewing a note photo full-screen, then rotating,
restored the same note editor but closed the preview -- both when
the dialog was already showing and while the full image was still
loading. The saved state kept the draft but not the preview target.

The gate must expose the active photo id (loading or showing) so
onSaveInstanceState can persist just that id (never the bitmap),
and recreation must reopen that same photo when it still belongs
to the restored draft. A user-dismissed preview clears the gate,
so nothing is saved and nothing reopens.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / 'app/src/main/java/com/example/travelguide/notes/'
ACTIVITY = (BASE / 'TravelNotesActivity.java').read_text(encoding='utf-8')
GATE = (BASE / 'PhotoPreviewGate.java').read_text(encoding='utf-8')


def method(source, signature):
    match = re.search(re.escape(signature) + r' \{.*?\n    }', source, re.S)
    assert match, signature
    return match.group(0)


class NotePhotoPreviewRotation(unittest.TestCase):
    def test_gate_exposes_active_photo(self):
        self.assertIn('String current()', GATE,
                      'gate must expose the loading/showing photo id '
                      'so it can ride saved state (#704)')

    def test_save_persists_preview_photo_id(self):
        body = method(ACTIVITY, 'protected void onSaveInstanceState(Bundle out)')
        self.assertIn('photoPreview.current()', body)
        self.assertIn('"previewPhoto"', body,
                      'active preview photo id must be saved (#704)')

    def test_recreation_reopens_same_photo(self):
        body = method(ACTIVITY, 'public void onCreate(Bundle savedState)')
        self.assertIn('getString("previewPhoto")', body)
        self.assertIn('openPhoto(', body,
                      'recreation must reopen the saved preview (#704)')
        self.assertIn('draft.photos.contains(', body,
                      'only reopen a photo still in the restored '
                      'draft (#704)')


if __name__ == '__main__':
    unittest.main()
