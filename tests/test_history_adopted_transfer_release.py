"""Host regression for issue #635: history page B started an
import; page A, resumed (or created) while it ran, correctly
adopted the shared transfer occupation (#606) and could not open
a second import/export. But the import outcome travels through
HistoryPendingImport to B alone -- settle() released the shared
flag without telling A -- so A's copied occupation was never
released: import/export stayed dead on A even after leaving and
returning, while a page created after completion worked. (An
export completion did release A, via publish.)

The waiting instance must release exactly the occupation it
adopted, by token, when that transfer settles -- immediately if
it is the resumed page, on return if it was paused -- without
clearing its own picker, a preparing export, or a newer
transfer's occupation, and without re-running the import.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')
MAILBOX = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'HistoryTransferMailbox.java').read_text(encoding='utf-8')


def method(source, name):
    start = source.index(name)
    end = source.index('\n    }', start)
    return source[start:end]


class HistoryAdoptedTransferRelease(unittest.TestCase):
    def test_adoption_records_the_transfer_token(self):
        self.assertIn('private long adoptedTransfer;', ACTIVITY)
        self.assertIn('long active = TRANSFER.activeToken();', ACTIVITY)
        self.assertIn('adoptedTransfer = active;', ACTIVITY)
        self.assertIn('synchronized long activeToken()', MAILBOX)

    def test_settle_notifies_the_waiting_page(self):
        self.assertIn('default void onSettled(long token)', MAILBOX)
        settle = method(MAILBOX, 'void settle(long token)')
        self.assertIn('onSettled(token)', settle,
                      'settling an import must tell the page that '
                      'adopted its occupation, not only clear the '
                      'shared flag (#616 released the flag; the '
                      'waiting copy stayed)')
        self.assertIn('releaseAdoptedTransfer(token)', ACTIVITY)

    def test_release_is_by_token_and_keeps_own_work(self):
        release = method(ACTIVITY, 'private void releaseAdoptedTransfer(')
        self.assertIn('active == adoptedTransfer', release,
                      'while the adopted transfer still runs, its '
                      'occupation stands; only once it has settled '
                      '(or a newer transfer owns the flag) does the '
                      'waiting copy give way')
        self.assertIn('attachedHistoryImport != null', release,
                      'the import owner keeps its occupation until '
                      'its outcome is delivered')
        self.assertIn('pickerOpen', release,
                      'its own open picker is not cleared')
        self.assertIn('preparingExport', release,
                      'its own preparing export is not cleared')
        self.assertIn('importingOrExporting = false;', release)

    def test_returning_page_releases_a_settled_adoption(self):
        on_resume = ACTIVITY[ACTIVITY.index('protected void onResume('):
                             ACTIVITY.index('protected void onPause(')]
        self.assertIn('releaseAdoptedTransfer(adoptedTransfer)', on_resume,
                      'a page paused while the import settled '
                      'releases the stale copy on return')
        # Adoption still precedes attach (#606 contract).
        self.assertLess(on_resume.index('TRANSFER.activeToken()'),
                        on_resume.index('TRANSFER.attach('))

    def test_import_still_runs_once_through_its_own_outcome(self):
        complete = method(ACTIVITY, 'private void completeImport(')
        self.assertIn('TRANSFER.settle(transfer);', complete)
        self.assertIn('pending.complete(outcome);', complete)
        self.assertEqual(1, ACTIVITY.count('store.importCopy('))


if __name__ == '__main__':
    unittest.main()
