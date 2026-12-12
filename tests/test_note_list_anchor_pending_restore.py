"""Host regression for issue #681: rotating the travel-notes list
again before the first restore's posted scroll ran lost the
recovered browsing position. restoreListAnchor cleared the anchor
before queueing scroll.post, so a save in that window recaptured
the not-yet-scrolled viewport (the list top) and overwrote the
recovered position.

The anchor must stay live until the posted scroll actually
applies, so captureVisibleListAnchor (which never overwrites an
active anchor) and onSaveInstanceState hand the original anchor
to the next incarnation. Clearing inside the post must not drop
a newer anchor captured in the meantime.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


def method(name):
    start = NOTES.index(f'void {name}(')
    end = NOTES.index('\n    }', start)
    return NOTES[start:end]


class NoteListAnchorPendingRestore(unittest.TestCase):
    def test_anchor_consumed_only_when_posted_scroll_applies(self):
        restore = method('restoreListAnchor')
        post = restore.index('scroll.post(')
        before_post = restore[:post]
        # The only pre-post clearing allowed is the invalid-target
        # path, which returns without queueing a scroll.
        self.assertIn('target < 0', before_post)
        queued = restore[post:]
        self.assertIn('scroll.scrollTo(', queued,
                      'posted runnable applies the restore scroll')
        self.assertIn('listAnchor = NoteListAnchor.none();', queued,
                      'anchor is consumed inside the posted scroll, '
                      'not before it runs (#681)')
        # No unconditional clear ahead of the post: every clear
        # before the post sits on a returning invalid-target path.
        for chunk in before_post.split('listAnchor = NoteListAnchor.none();')[:-1]:
            lines = [line.strip() for line in chunk.splitlines()
                     if line.strip()]
            self.assertTrue(lines and
                            'if (target < 0' in lines[-1],
                            'anchor cleared before the posted scroll '
                            'ran; a second rotation in that window '
                            'recaptures the list top (#681)')

    def test_posted_scroll_does_not_drop_newer_anchor(self):
        restore = method('restoreListAnchor')
        queued = restore[restore.index('scroll.post('):]
        self.assertIn('listAnchor ==', queued,
                      'clearing is identity-guarded so an anchor '
                      'captured after queueing (tap to open) is '
                      'not dropped by the stale post (#681)')

    def test_save_hands_pending_anchor_to_next_incarnation(self):
        capture = method('captureVisibleListAnchor')
        self.assertIn('listAnchor.isActive()', capture,
                      'a pending (unapplied) anchor blocks '
                      'recapture from the unscrolled viewport')


if __name__ == '__main__':
    unittest.main()
