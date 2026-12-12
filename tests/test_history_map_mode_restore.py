"""Host regression for issue #460: the history route map kept its
walk/drive choice only in a field initialised to WALK and saveMap()
persisted just the SDK map state, so rotation reset a driving user
back to walking. The mode must ride in the saved state and the
recreated map must start checked on the restored mode; a fresh open
(no saved mode) still defaults to walking. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteMap.java').read_text(encoding='utf-8')


def body(pattern):
    return re.search(pattern, MAP, re.S).group(0)


class HistoryMapModeRestore(unittest.TestCase):
    def test_save_map_persists_mode(self):
        save = body(r'void saveMap\(Bundle state\) \{.*?\n    }')
        self.assertRegex(save, r'putString\([^,]+,\s*mode\.name\(\)\)',
                         'saveMap must persist the walk/drive mode')

    def test_constructor_restores_mode(self):
        ctor = body(r'ItineraryRouteMap\(Activity activity, Bundle savedState\)'
                    r' \{.*?\n    }')
        self.assertRegex(ctor, r'getString\(',
                         'constructor must read the saved mode')
        self.assertIn('RouteEstimate.Mode.DRIVE', ctor,
                      'constructor must be able to restore DRIVE')

    def test_initial_check_follows_restored_mode(self):
        self.assertNotIn('modeControls.check(walkButton.getId());', MAP,
                         'initial check must not unconditionally pick walking')
        self.assertRegex(MAP, r'modeControls\.check\(mode == RouteEstimate\.Mode\.DRIVE'
                              r'\s+\? driveButton\.getId\(\) : walkButton\.getId\(\)\)')


if __name__ == '__main__':
    unittest.main()
