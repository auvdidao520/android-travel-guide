"""Host regression for issue #606: two history pages can exist for
the same local library. A page created while another page's file
write is in flight correctly adopts TRANSFER.inFlight() in
onCreate, but an already-existing page returning to the front kept
its stale instance flag and could open the import picker over the
other page's write. Resuming must adopt the shared in-flight
state; the outcome delivery then releases it. Source-contract
check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def method(name):
    start = ACTIVITY.index(f'private void {name}(')
    nxt = ACTIVITY.find('\n    private ', start + 1)
    return ACTIVITY[start:nxt if nxt != -1 else len(ACTIVITY)]


class HistoryResumeAdoptsTransfer(unittest.TestCase):
    def test_resume_adopts_shared_in_flight_write(self):
        on_resume = ACTIVITY[ACTIVITY.index('protected void onResume('):
                             ACTIVITY.index('protected void onPause(')]
        # Busy and token from one consistent read (#653); a
        # non-zero active token is the shared in-flight write.
        self.assertIn('long active = TRANSFER.activeToken();', on_resume)
        self.assertIn('if (active != 0) {', on_resume)
        self.assertIn('importingOrExporting = true;', on_resume,
                      'a returning old page must see another '
                      'page\'s write (#606)')
        # Adoption precedes attach: a held outcome delivered by
        # attach (write already settled) must still release the flag.
        self.assertLess(on_resume.index('TRANSFER.activeToken()'),
                        on_resume.index('TRANSFER.attach('))

    def test_prepared_picker_also_waits_for_transfer_and_wakes_on_settlement(self):
        # #804: HistoryExportGateHostTest covers ordering. Both the
        # background preparation callback and resume must use that gate;
        # settlement in the foreground needs no second resume.
        resume = ACTIVITY[ACTIVITY.index('protected void onResume('):
                          ACTIVITY.index('protected void onPause(')]
        self.assertLess(resume.index('TRANSFER.attach('), resume.index('showPreparedExport();'))
        self.assertIn('showPreparedExport();', method('prepareExport'))
        self.assertEqual(1, ACTIVITY.count('launchExportPicker();'))
        show = method('showPreparedExport')
        self.assertLess(show.index('TRANSFER.inFlight()'), show.index('launchExportPicker();'))
        settled = ACTIVITY[ACTIVITY.index('void onSettled('):ACTIVITY.index('private boolean legacy')]
        self.assertLess(settled.index('releaseAdoptedTransfer(token)'),
                        settled.index('showPreparedExport();'))

    def test_entries_still_check_busy_and_outcome_releases(self):
        self.assertIn('if (legacy || importingOrExporting || pendingExport != null) return;',
                      method('chooseImport'))
        self.assertIn('if (legacy || importingOrExporting || pendingExport != null) return;',
                      method('prepareExport'))
        self.assertIn('importingOrExporting = false;', method('deliverTransfer'))


if __name__ == '__main__':
    unittest.main()
