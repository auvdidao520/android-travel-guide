"""Issue #404: a received note whose JPEG relies on EXIF Orientation=6
displayed sideways after import. NoteTransfer decoded the raw pixels
and NotesStore re-encoded them without the tag, dropping the
direction. The received-note path must apply the shared
OrientedBitmap correction (as the local picker and avatar paths do)
before the metadata-free re-encode.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
TRANSFER = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
            '/NoteTransfer.java').read_text(encoding='utf-8')


class NoteImportPhotoOrientation(unittest.TestCase):
    def test_received_photo_is_oriented_before_reencode(self):
        self.assertIn('OrientedBitmap.fromJpeg(', TRANSFER)


if __name__ == '__main__':
    unittest.main()
