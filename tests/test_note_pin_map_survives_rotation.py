"""Issue #838: a note's 在地图上查看 handed its pin id to 「我的」
and closed; rotating while 「我的」 read the saved place (or after
the launch was deferred) lost the jump entirely -- no map, no note.
The undelivered pin launch must ride in saved state (only while it
is still the latest, undelivered claim) and the recreated page must
re-read and open it exactly once; a superseded or delivered launch
must not resurrect. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/'
           'DeviceProfileActivity.java').read_text(encoding='utf-8')
GATE = (ROOT / 'app/src/main/java/com/example/travelguide/'
        'ProfileLaunchGate.java').read_text(encoding='utf-8')


class NotePinMapSurvivesRotation(unittest.TestCase):
    def test_undelivered_latest_pin_saved(self):
        save = re.search(r'protected void onSaveInstanceState.*?\n    }',
                         PROFILE, re.S).group(0)
        self.assertIn('pendingPinId', save)
        self.assertIn('isLatestLaunch(pendingPinClaim)', save,
                      'only the latest claim survives (#627/#838)')
        self.assertIn('savedMapGate.inFlight(pendingPinId)', save,
                      'only an undelivered launch survives (#838)')

    def test_recreated_page_reopens_once_on_resume(self):
        resume = re.search(r'protected void onResume\(\).*?\n    }',
                           PROFILE, re.S).group(0)
        self.assertIn('restoredPinId', resume)
        self.assertIn('openSavedOnMap(restoredPin)', resume)
        self.assertIn('restoredPinId = null', resume,
                      'consumed once, never replayed (#838)')

    def test_open_records_pending_pin_and_delivery_clears_it(self):
        opened = re.search(r'private void openSavedOnMap.*?\n    }',
                           PROFILE, re.S).group(0)
        self.assertIn('pendingPinId = id', opened)
        self.assertIn('pendingPinId = null', opened,
                      'delivery clears the saved launch (#838)')

    def test_gate_reports_in_flight_claim(self):
        self.assertIn('boolean inFlight(String key)', GATE)
        self.assertIn('long claimOf(String key)', GATE)


if __name__ == '__main__':
    unittest.main()
