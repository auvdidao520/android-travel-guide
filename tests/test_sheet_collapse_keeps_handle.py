"""Issue #833: in a low landscape window (800x360, stage 277dp) the
route sheet's fixed 120dp collapsed offset pushed the whole 28dp
handle below the stage ([312,340) in a 277dp container), so the
collapsed sheet could never be reopened by tap or drag. The
collapsed offset must be capped by the stage's actual height so the
handle stays inside the clickable area, for the tap toggle, the drag
snaps and a restored collapsed sheet alike; large windows keep the
120dp/196dp offsets. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryRouteActivity.java').read_text(encoding='utf-8')
TRAVEL_UI = (ROOT / 'app/src/main/java/com/example/travelguide/ui/'
             'TravelUi.java').read_text(encoding='utf-8')


class SheetCollapseKeepsHandle(unittest.TestCase):
    def test_collapsed_offset_capped_by_stage_height(self):
        self.assertIn('collapsedOffsetPx()', ACTIVITY)
        helper = re.search(r'private int collapsedOffsetPx\(\).*?\n    }',
                           ACTIVITY, re.S)
        self.assertIsNotNone(helper, 'dynamic collapsed offset (#833)')
        body = helper.group(0)
        self.assertIn('sheetStage.getHeight()', body)
        self.assertIn('Math.min(desiredCollapsedPx', body)
        self.assertIn('Math.max(0,', body,
                      'too-short stage collapses no further than the handle')

    def test_toggle_drag_and_restore_share_the_capped_offset(self):
        self.assertIn('int target = sheetCollapsed ? 0 : collapsedOffsetPx();',
                      ACTIVITY, 'tap toggle uses the capped offset (#833)')
        self.assertIn('() -> new int[]{0, collapsedOffsetPx()}', ACTIVITY,
                      'drag snaps are re-read, not fixed at create (#833)')
        self.assertIn('sheet.setTranslationY(sheetCollapsed ? collapsedOffsetPx() : 0)',
                      ACTIVITY, 'restored/resized sheet re-caps (#833)')

    def test_drag_helper_accepts_dynamic_snaps(self):
        self.assertIn('Supplier<int[]> snapOffsetsPx', TRAVEL_UI)


if __name__ == '__main__':
    unittest.main()
