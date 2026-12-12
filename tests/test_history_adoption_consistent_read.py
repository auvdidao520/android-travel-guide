"""Host regression for issue #653: another history page's import
settled exactly while this page was resuming. onResume (and
onCreate) read the shared occupation in two separate calls --
inFlight() first, activeToken() second -- so a settle landing
between them left busy=true with adopted token 0: no release path
could ever clear it (releaseAdoptedTransfer returns on token 0,
onSettled already fired), and both file buttons stayed dead even
after leaving and returning. Completion fully before or after the
reads worked.

Adoption must take the busy flag and its token from one consistent
read: a non-zero active token is both, and no active token means
no adopted busy mark is left behind. Source-contract check, not
an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')
MAILBOX = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'HistoryTransferMailbox.java').read_text(encoding='utf-8')


class HistoryAdoptionConsistentRead(unittest.TestCase):
    def test_active_token_is_the_single_consistent_read(self):
        # activeToken() already returns 0 exactly when nothing is
        # in flight, under the same lock settle() clears under.
        self.assertIn('return inFlight ? activeTransfer : 0;', MAILBOX)

    def test_resume_adopts_busy_and_token_from_one_read(self):
        on_resume = ACTIVITY[ACTIVITY.index('protected void onResume('):
                             ACTIVITY.index('protected void onPause(')]
        self.assertNotIn('TRANSFER.inFlight()', on_resume,
                         'reading busy separately from its token '
                         'lets a settle between the reads strand '
                         'busy=true with token 0 (#653)')
        self.assertEqual(1, on_resume.count('TRANSFER.activeToken()'),
                         'one consistent read supplies both the '
                         'busy mark and the releasable token')
        self.assertIn('adoptedTransfer = active;', on_resume)
        # Adoption still precedes attach (#606 contract).
        self.assertLess(on_resume.index('TRANSFER.activeToken()'),
                        on_resume.index('TRANSFER.attach('))

    def test_create_adopts_busy_and_token_from_one_read(self):
        on_create = ACTIVITY[ACTIVITY.index('protected void onCreate('):
                             ACTIVITY.index('protected void onDestroy(')]
        self.assertNotIn('TRANSFER.inFlight()', on_create,
                         'a recreated page has the same split-read '
                         'window as a resuming one (#653)')
        self.assertEqual(1, on_create.count('TRANSFER.activeToken()'))
        self.assertIn('adoptedTransfer = active;', on_create)
        self.assertIn('importingOrExporting = active != 0;', on_create,
                      'no active transfer, no busy mark: nothing '
                      'unreleasable is left behind')


if __name__ == '__main__':
    unittest.main()
