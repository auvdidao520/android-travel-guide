"""Issue #668: from 「我的」, tapping a saved place's 「在地图查看」
starts an async read that claims the shared launch order (#627).
Tapping a synchronous entry next -- 「历史行程」, 「收藏地点」, the
account card, or a history row's 「打开行程」 -- launched that page
at once but never claimed the order, so the earlier map outcome
still delivered right after it (read landed before pause) or popped
up on return (deferred while paused). The later explicit choice
must supersede the undelivered earlier navigation; a lone saved-map
tap still opens, and pure tab switches keep deferring (#354).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide'
           '/DeviceProfileActivity.java').read_text(encoding='utf-8')


def method(name, signature):
    return re.search(
        r'private void ' + name + r'\(' + signature + r'\) \{.*?\n    \}\n',
        PROFILE, re.S).group(0)


class ProfileDirectOpenSupersedesPending(unittest.TestCase):
    def test_sync_open_claims_before_launching(self):
        body = method('open', r'Class<\? extends Activity> screen')
        # Every synchronous launch in open() is preceded by a claim
        # that supersedes any undelivered earlier navigation.
        launches = [m.start() for m in re.finditer(r'startActivity\(', body)]
        self.assertTrue(launches)
        for at in launches:
            self.assertIn('pendingLaunches.claimLaunch()', body[:at])

    def test_notes_branch_leaves_claim_to_its_gate(self):
        # A duplicate tap reuses the in-flight read; an extra
        # claim would supersede the very read being selected.
        body = method('open', r'Class<\? extends Activity> screen')
        notes = body.index('openNotes(null)')
        self.assertNotIn('claimLaunch', body[body.rindex('TravelNotesActivity', 0, notes):notes])
        notes_body = method('openNotes', r'String noteId')
        self.assertIn('notesLaunch.beginLaunch(noteId, pendingLaunches)', notes_body)
        self.assertNotIn('pendingLaunches.claimLaunch()', notes_body)
        # The same overview button must remain selectable after choosing B.
        self.assertNotIn('setEnabled(false)', notes_body)

    def test_history_row_direct_open_claims_before_launching(self):
        direct = re.search(
            r'new Direct\("打开行程", \(\) -> \{.*?\}\);', PROFILE, re.S).group(0)
        claim = direct.index('pendingLaunches.claimLaunch()')
        for m in re.finditer(r'startActivity\(', direct):
            self.assertLess(claim, m.start())


if __name__ == '__main__':
    unittest.main()
