"""Issue #671: two history trips on the same month/day/time in
different years rendered identically in the history list (badge
M月/d日 + HH:mm caption) and the 「我的」 preview (M月d日 HH:mm),
yet each card directly offers open/export for its own record -- the
wrong year's trip could be exported without opening the detail.
Entries outside the current year must carry their year before
selection/export, as the notes list already does; the record id and
timestamp are untouched. Source-contract check; the year decision
itself is host-tested in HistoryDetailHostTest.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/'
           'DeviceProfileActivity.java').read_text(encoding='utf-8')
DETAIL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
          'HistoryDetail.java').read_text(encoding='utf-8')


class HistoryYearVisible(unittest.TestCase):
    def test_year_decision_is_shared_and_pure(self):
        self.assertIn('public static String datePattern(', DETAIL)
        self.assertIn('"yyyy年M月d日 HH:mm"', DETAIL)

    def test_history_caption_carries_year_outside_current_year(self):
        self.assertRegex(
            HISTORY, r'HistoryDetail\.datePattern\(\s*item\.createdAt,')
        # The export action names its record with the same dated
        # label, so assistive selection can tell years apart too.
        self.assertIn('export.setContentDescription(', HISTORY)
        export = HISTORY[HISTORY.index('export.setContentDescription('):]
        self.assertIn('time', export[:200])

    def test_profile_preview_carries_year_outside_current_year(self):
        self.assertRegex(
            PROFILE, r'HistoryDetail\.datePattern\(\s*entry\.createdAt,')


if __name__ == '__main__':
    unittest.main()
