"""Host regression for issue #715: on 「我的」, tapping 「打开游记」
for one note and then, for a different
note was refused by the unkeyed notesLaunch gate, so only the first
note opened. Different notes are different requests: the gate must
be keyed by note id (as the saved-map gate is, #481), letting the
later tap claim the shared launch order (#627) and supersede the
earlier one, while a double tap on the same note is still refused.
Source-contract check; the keyed gate and claim order themselves
are covered by ProfileLaunchGateHostTest.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/'
            'DeviceProfileActivity.java').read_text(encoding='utf-8')


def open_notes():
    start = ACTIVITY.index('private void openNotes(')
    nxt = ACTIVITY.find('\n    @Override', start + 1)
    return ACTIVITY[start:nxt if nxt != -1 else len(ACTIVITY)]


class ProfileNotesDifferentNoteSupersedes(unittest.TestCase):
    def test_notes_gate_is_keyed_by_note_id(self):
        body = open_notes()
        self.assertIn('notesLaunch.beginLaunch(noteId, pendingLaunches)', body,
                      'a different note must not be refused as a '
                      'double tap (#715)')
        self.assertNotIn('notesLaunch.tryBegin()', body)
        self.assertNotIn('notesLaunch.finish()', body,
                         'releasing must free only this note\'s key')
        self.assertIn('notesLaunch.finish(noteId)', body)

    def test_later_tap_claims_shared_launch_order(self):
        body = open_notes()
        # Since #812 no pins load here; the claim still precedes
        # building/delivering the launch.
        self.assertLess(body.index('if (claim == 0) return;'),
                        body.index('withSavedPinsLoad'))
        self.assertIn('pendingLaunches.isLatestLaunch(claim)', body,
                      'the superseded earlier note must not launch')


if __name__ == '__main__':
    unittest.main()
