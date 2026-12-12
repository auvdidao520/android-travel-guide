"""Host regression for issue #630: a portrait JPEG (EXIF
Orientation=6) imported as a note photo or avatar was corrected
into a new bitmap and the source recycled, but when the provider's
EXIF stream then threw IOException from close(), try-with-resources
discarded the corrected return value and the catch handed back the
already-recycled source, so compressing it failed. A close failure
after a successful orientation must keep the corrected bitmap; only
failing to open/read the EXIF stream falls back to the decoded
image. Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'NotesStore.java').read_text(encoding='utf-8')
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
           'AccountStore.java').read_text(encoding='utf-8')


class ExifStreamCloseKeepsBitmap(unittest.TestCase):
    def test_notes_import_keeps_corrected_bitmap(self):
        start = NOTES.index('private Bitmap orientJpeg(')
        body = NOTES[start:NOTES.index('private InputStream open(', start)]
        self.assertNotIn('return OrientedBitmap.fromJpeg', body,
                         'close() must not discard the corrected bitmap')
        self.assertIn('oriented = OrientedBitmap.fromJpeg(source, stream);', body)
        self.assertIn('return oriented;', body)
        self.assertNotIn('return source;', body,
                         'the source may already be recycled (#630)')

    def test_avatar_import_keeps_corrected_bitmap(self):
        start = ACCOUNT.index('private Bitmap decodeAvatar(')
        body = ACCOUNT[start:ACCOUNT.index('private InputStream openImage(', start)]
        self.assertNotIn('return OrientedBitmap.fromJpeg', body,
                         'close() must not discard the corrected bitmap')
        self.assertIn('oriented = OrientedBitmap.fromJpeg(bmp, stream);', body)
        self.assertIn('return oriented;', body)
        self.assertNotIn('return bmp; // The decoded image is usable', body,
                         'bmp may already be recycled (#630)')

    def test_close_failure_is_ignored_not_fatal(self):
        for source in (NOTES, ACCOUNT):
            self.assertIn('catch (IOException ignoredClose)', source)


if __name__ == '__main__':
    unittest.main()
