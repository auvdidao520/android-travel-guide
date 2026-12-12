"""Issue #670: a note photo that decoded fine was rejected when the
provider stream threw IOException only from close() -- after the
bounds read or after the pixel decode (PNG included, so the #630
EXIF-stream fix never covered it). Once usable bounds or pixels are
in hand, a close-only failure must not fail the import; opening,
reading or decoding for real still rejects the photo, decided by
the existing bounds/bitmap checks. Source-contract check, not an
Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'NotesStore.java').read_text(encoding='utf-8')


def decode_body():
    start = NOTES.index('private Bitmap decode(Uri uri)')
    return NOTES[start:NOTES.index('private Bitmap orientJpeg(', start)]


class NotePhotoDecodeCloseFailure(unittest.TestCase):
    def test_bounds_and_pixel_reads_ignore_close_failure(self):
        body = decode_body()
        # Neither read may use try-with-resources: its close() would
        # discard already-decoded bounds/pixels on a close-only error.
        self.assertNotIn('try (InputStream stream = open(uri))', body)
        # Both streams are closed explicitly with the close failure
        # ignored, as the EXIF stream already is (#630).
        self.assertEqual(
            2, len(re.findall(r'catch \(IOException ignoredClose\)', body)))

    def test_real_decode_failure_still_rejected(self):
        body = decode_body()
        # Usability is still decided after each read: bad bounds or a
        # null bitmap reject the photo regardless of close behaviour.
        self.assertIn('bounds.outWidth <= 0 || bounds.outHeight <= 0', body)
        self.assertIn('if (bitmap == null) throw new IOException', body)
        # Opening the provider stream still propagates its failure.
        self.assertIn('InputStream stream = open(uri);', body)


if __name__ == '__main__':
    unittest.main()
