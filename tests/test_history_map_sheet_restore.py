"""Host regression for issue #711: collapsing the stop sheet on the
history route map, then rotating, recreated the page with the sheet
expanded over the map again. The collapse choice lived only in an
instance field and a pixel translation; onSaveInstanceState kept
the map camera, visits and draft but not the sheet. The boolean
choice must ride in the saved state and be re-applied at the new
orientation's collapsed offset (196dp portrait / 120dp landscape),
never by copying the old pixel offset; a fresh open (no saved
state) keeps the expanded default. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class HistoryMapSheetRestore(unittest.TestCase):
    def test_sheet_choice_saved(self):
        save = re.search(
            r'protected void onSaveInstanceState\(Bundle state\) \{.*?\n    }',
            ACTIVITY, re.S).group(0)
        self.assertIn('putBoolean', save)
        self.assertIn('sheetCollapsed', save,
                      'collapse choice must survive recreation (#711)')

    def test_sheet_choice_restored_at_new_orientation_offset(self):
        self.assertRegex(
            ACTIVITY,
            r'sheetCollapsed\s*=\s*state != null && state\.getBoolean\(',
            'recreation restores the choice; fresh open defaults '
            'expanded (#711)')
        self.assertIn(
            'sheet.setTranslationY(sheetCollapsed ? collapsedOffsetPx() : 0)',
            ACTIVITY,
            'restore applies the new orientation collapsed '
            'offset (capped by stage height, #833), not the old '
            'pixels (#711)')


if __name__ == '__main__':
    unittest.main()
