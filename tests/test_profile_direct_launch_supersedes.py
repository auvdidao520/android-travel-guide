"""Issue #668: on 「我的」, tapping a saved place's 「在地图查看」 starts
an async read; tapping 「历史行程」 (a direct, synchronous entry)
before it lands opened history, but the late map outcome was still
the latest launch claim (#627 only covered the two async entries),
so it launched over / after history -- immediately if it landed
before onPause, or on return to 「我的」 if it deferred.

Every accepted new page navigation from this page, direct or async,
must claim the shared launch order and thereby supersede any
undelivered earlier outcome. A refused double tap must not claim
(the notes entry keeps claiming only after its own gate accepts),
and pure tab switching is untouched so #354 deferral still works.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide'
           '/DeviceProfileActivity.java').read_text(encoding='utf-8')


def method(name):
    return re.search(r'private void ' + name + r'\(.*?\\n    \\}\\n',
                     PROFILE, re.S).group(0)


class ProfileDirectLaunchSupersedes(unittest.TestCase):
    def test_direct_open_claims_before_starting(self):
        body = method('open')
        # Both direct branches (saved places and every other direct
        # screen, history/account included) claim before launching,
        # so an earlier async outcome is no longer the latest and
        # is released instead of delivered or deferred.
        self.assertEqual(2, body.count('pendingLaunches.claimLaunch();'))
        claims = [m.start() for m in
                  re.finditer(r'pendingLaunches\\.claimLaunch\\(\\);', body)]
        starts = [m.start() for m in re.finditer(r'startActivity\\(', body)]
        self.assertEqual(len(claims), len(starts))
        for claim, start in zip(claims, starts):
            self.assertLess(claim, start)

    def test_notes_delegation_does_not_claim_before_its_gate(self):
        body = method('open')
        # The notes branch delegates; openNotes claims only after
        # its double-tap gate accepts, so a refused second tap
        # cannot supersede the first tap's pending launch.
        notes_at = body.index('openNotes(null, trigger);')
        self.assertNotIn('claimLaunch', body[body.rindex('}', 0, notes_at):notes_at])
        notes = method('openNotes')
        self.assertLess(notes.index('notesLaunch.tryBegin()'),
                        notes.index('pendingLaunches.claimLaunch();'))

    def test_history_direct_action_claims_before_starting(self):
        block = re.search(r'historyDirect\\.put\\(.*?\\}\\);', PROFILE, re.S).group(0)
        self.assertIn('pendingLaunches.claimLaunch();', block)
        self.assertLess(block.index('pendingLaunches.claimLaunch();'),
                        block.index('startActivity('))


if __name__ == '__main__':
    unittest.main()
