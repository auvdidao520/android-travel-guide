"""Issue #443: opening a note from 「我的」 reads saved pins async; if the
user switches tab meanwhile, the late callback launched the notebook
over the page now in front. Like the saved-map entry (#354), a paused
page must defer the launch until it resumes (once, gate held), and a
finishing/destroyed page must drop it.

Issue #627: the saved-map and notebook entries each kept their own
deferred queue, so tapping map then notes, switching tab, and
returning launched both pages from one resume. Across both entries
there must be a single pending launch: only the last tap's target is
restored, and a superseded outcome releases its gate instead of
launching."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/DeviceProfileActivity.java').read_text(encoding='utf-8')


class ProfileNotesDeferred(unittest.TestCase):
    def test_open_notes_defers_while_paused(self):
        block = re.search(r'private void openNotes\(.*?\n    \}\n', PROFILE, re.S).group(0)
        self.assertIn('savedMapDelivery(', block)
        self.assertIn('deferLaunch(', block)

    def test_resume_delivers_one_pending_launch_once(self):
        block = re.search(r'protected void onResume\(\) \{.*?\n    \}\n', PROFILE, re.S).group(0)
        self.assertIn('takePendingLaunch()', block)
        # One shared slot, not one queue per entry (#627).
        self.assertNotIn('pendingSavedMap', PROFILE)
        self.assertNotIn('pendingNotes', PROFILE)

    def test_both_entries_claim_the_same_launch_order(self):
        saved = re.search(r'private void openSavedOnMap\(.*?\n    \}\n', PROFILE, re.S).group(0)
        notes = re.search(r'private void openNotes\(.*?\n    \}\n', PROFILE, re.S).group(0)
        self.assertIn('beginLaunch(id, pendingLaunches)', saved)
        self.assertIn('beginLaunch(noteId, pendingLaunches)', notes)
        self.assertIn('deferLaunch(', saved)


if __name__ == '__main__':
    unittest.main()
