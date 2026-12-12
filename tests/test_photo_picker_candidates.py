"""Issue #403: picking eight photos into an empty note dropped the
eighth before the importer ever saw it. The Activity truncated the
picker result at MAX_PHOTOS+1 candidates, while PendingPhotoImport
keeps a bounded fallback pool (maxPhotos + free slots) so a photo
that fails to read does not spend a slot (#217/#352). The picker
hand-off must keep that whole candidate pool.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
            '/TravelNotesActivity.java').read_text(encoding='utf-8')
PENDING = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
           '/PendingPhotoImport.java').read_text(encoding='utf-8')


class PhotoPickerCandidates(unittest.TestCase):
    def test_picker_keeps_fallback_candidates(self):
        # The old bound kept at most MAX_PHOTOS+1 URIs (7 of 8 picked).
        self.assertNotIn('uris.size() <= NotesStore.MAX_PHOTOS', ACTIVITY)
        # The hand-off bound is the importer's declared candidate pool.
        self.assertIn('PendingPhotoImport.candidateLimit(', ACTIVITY)
        self.assertIn('static int candidateLimit(', PENDING)


if __name__ == '__main__':
    unittest.main()
