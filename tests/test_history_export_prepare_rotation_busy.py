"""Issue #574: rotating while a confirmed history export is still
being prepared (picker not yet shown) re-prepares it on the restored
page (#342), but onCreate then overwrote the busy flag prepareExport
had just set with TRANSFER.inFlight() -- preparation is not a
transfer, so that read false and the restored page let the user open
the import picker over the still-preparing export. The in-flight
transfer state must be adopted before re-preparing, so the busy flag
survives recreation exactly as it blocks import/export without
rotation. Source wiring check, mirroring
test_history_import_rotation.py (#450); not an Android runtime test.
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


class ExportPrepareRotationBusy(unittest.TestCase):
    def test_transfer_state_adopted_before_repreparing(self):
        on_create = ACTIVITY[ACTIVITY.index('protected void onCreate('):
                             ACTIVITY.index('protected void onDestroy(')]
        # One consistent read (#653): busy derives from the token.
        adopt = on_create.index('importingOrExporting = active != 0;')
        reprepare = on_create.index('prepareExport(preparingExport.tripId)')
        self.assertLess(
            adopt, reprepare,
            'busy flag from re-preparing must not be overwritten (#574)')

    def test_import_and_export_still_check_busy_flag(self):
        self.assertIn('if (legacy || importingOrExporting || pendingExport != null) return;',
                      method('chooseImport'))
        self.assertIn('if (legacy || importingOrExporting || pendingExport != null) return;',
                      method('prepareExport'))
        # Re-preparing sets the flag the restored page then honours.
        self.assertIn('importingOrExporting = true;', method('prepareExport'))


if __name__ == '__main__':
    unittest.main()
