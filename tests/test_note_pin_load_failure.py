"""Issue #333: opening a note while the saved-places read transiently
fails silently dropped the 关联地点 entry (failure was swallowed and
the editor hid the entry for an empty candidate list). The failure
must travel with the intent, keep the entry visible as a retry, and
re-reading must restore the candidates in place."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/DeviceProfileActivity.java').read_text(encoding='utf-8')
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/TravelNotesActivity.java').read_text(encoding='utf-8')

class NotePinLoadFailure(unittest.TestCase):
    def test_failure_is_carried_not_swallowed(self):
        self.assertIn('withSavedPinsFailed', PROFILE)
        self.assertNotIn('Notebook still opens without pins', PROFILE)
        self.assertIn('EXTRA_PINS_LOAD_FAILED', NOTES)
    def test_entry_kept_with_retry(self):
        self.assertIn('收藏读取失败', NOTES)
        self.assertIn('retryPins', NOTES)
        self.assertIn('SavedPlaceLinks.forNotebook', NOTES)

if __name__ == '__main__':
    unittest.main()
