"""Issue #443: opening a note from 「我的」 reads saved pins async; if the
user switches tab meanwhile, the late callback launched the notebook
over the page now in front. Like the saved-map entry (#354), a paused
page must defer the launch until it resumes (once, gate held), and a
finishing/destroyed page must drop it."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/DeviceProfileActivity.java').read_text(encoding='utf-8')


class ProfileNotesDeferred(unittest.TestCase):
    def test_open_notes_defers_while_paused(self):
        block = re.search(r'private void openNotes\(.*?\n    \}\n', PROFILE, re.S).group(0)
        self.assertIn('pendingNotes', block)
        self.assertIn('savedMapDelivery(', block)
        self.assertIn('case DEFER: pendingNotes = deliver', block)

    def test_resume_delivers_pending_notes_once(self):
        block = re.search(r'protected void onResume\(\) \{.*?\n    \}\n', PROFILE, re.S).group(0)
        self.assertIn('pendingNotes', block)
        self.assertIn('pendingNotes = null', block)


if __name__ == '__main__':
    unittest.main()
