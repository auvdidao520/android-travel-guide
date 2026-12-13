"""Issue #450: importing a history trip and rotating while the file
is read swallowed the result -- finishTransfer only notified the
destroyed instance. The outcome must be retained (HistoryPendingImport,
mirroring the note import #400), saved-state must mark the pending
import, and the recreated page must receive it exactly once without
re-running the import. Source wiring check; the delivery rules are
host-tested in HistoryPendingImportHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class HistoryImportRotation(unittest.TestCase):
    def test_outcome_is_retained_not_sent_to_destroyed_instance(self):
        self.assertIn('HistoryPendingImport', ACTIVITY)
        self.assertIn('retainedHistoryImport', ACTIVITY)
        import_copy = ACTIVITY[ACTIVITY.index('private void importCopy('):]
        import_copy = import_copy[:import_copy.index('\n    private void writeExport(')]
        self.assertIn('.complete(', import_copy,
                      'import records its outcome in the retained holder')
        self.assertNotIn('finishTransfer(status, imported)', import_copy,
                         'import outcome no longer goes only to the old instance')

    def test_finished_import_releases_shared_transfer_state(self):
        # Issue #616: importCopy occupies the shared mailbox, so
        # every completion path must settle that token; clearing
        # only the current page's flag left a reopened history page
        # permanently busy. The outcome itself still travels via
        # HistoryPendingImport exactly once.
        import_copy = ACTIVITY[ACTIVITY.index('private void importCopy('):]
        import_copy = import_copy[:import_copy.index('\n    /** Show the retained import outcome')]
        self.assertIn('long transfer = TRANSFER.begin();', import_copy)
        self.assertIn('TRANSFER.settle(transfer);', import_copy)
        # Bad-file, read-failure and save paths all settle: success
        # and every failure release the occupation.
        self.assertEqual(3, import_copy.count('completeImport(pending, transfer'))
        # Settle precedes completing the retained outcome, so the
        # page woken by the outcome already sees the release.
        self.assertLess(import_copy.index('TRANSFER.settle(transfer);'),
                        import_copy.index('pending.complete('))

    def test_pending_import_rides_in_saved_state(self):
        self.assertIn('PENDING_HISTORY_IMPORT', ACTIVITY)
        save = ACTIVITY[ACTIVITY.index('protected void onSaveInstanceState('):]
        self.assertIn('PENDING_HISTORY_IMPORT', save,
                      'recreation knows an import outcome is still owed')

    def test_reopened_page_receives_without_saved_state(self):
        # Issue #778: backing out of history mid-import finishes the
        # page (no saved state), and reopening it fresh only adopted
        # the shared busy state -- the retained outcome was never
        # attached, so success/failure was never shown even though
        # the import ran exactly once. A fresh (or resumed) history
        # page must attach the retained import whether or not saved
        # state marked it; the unconfirmed notice stays only for a
        # saved-state-marked import whose retained outcome is gone
        # (process death).
        self.assertIn('attachRetainedHistoryImport', ACTIVITY)
        create = ACTIVITY[ACTIVITY.index('protected void onCreate('):]
        create = create[:create.index('protected void onDestroy(')]
        self.assertIn('attachRetainedHistoryImport();', create)
        resume = ACTIVITY[ACTIVITY.index('protected void onResume('):]
        resume = resume[:resume.index('protected void onPause(')]
        self.assertIn('attachRetainedHistoryImport();', resume,
                      'a page returning to the front also claims the '
                      'retained outcome exactly once (#778)')
        helper = ACTIVITY[ACTIVITY.index('private void attachRetainedHistoryImport('):]
        helper = helper[:helper.index('\n    }', helper.index('{'))]
        self.assertIn('legacy', helper)
        self.assertIn('isConsumed()', helper)
        self.assertIn('.attach(historyImportWakeup)', helper)

    def test_returning_owner_reclaims_or_releases_consumed_attachment(self):
        # #781: a reference left in the back stack does not imply
        # this page still owns the single wakeup or owes a notice.
        helper = ACTIVITY[ACTIVITY.index('private void attachRetainedHistoryImport('):]
        helper = helper[:helper.index('\n    }')]
        self.assertNotIn('legacy || attachedHistoryImport != null', helper)
        self.assertIn('if (attachedHistoryImport.attach(historyImportWakeup)) return;', helper)
        self.assertLess(helper.index('releaseHistoryImport();'),
                        helper.index('attachedHistoryImport = retainedHistoryImport;'))
        release = ACTIVITY[ACTIVITY.index('private void releaseHistoryImport('):]
        release = release[:release.index('\n    }')]
        self.assertIn('attachedHistoryImport = null;', release)
        self.assertIn('adoptedTransfer = TRANSFER.activeToken();', release)
        self.assertIn('adoptedTransfer != 0 || pickerOpen || exportPreparationRunning', release)

    def test_recreated_page_receives_and_detaches(self):
        self.assertIn('deliverHistoryImportOutcome', ACTIVITY)
        self.assertIn('.detach(', ACTIVITY,
                      'destroyed instance stops receiving wakeups')
        self.assertIn('导入结果未能确认', ACTIVITY,
                      'process death says unconfirmed instead of guessing')


if __name__ == '__main__':
    unittest.main()
