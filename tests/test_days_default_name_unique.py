"""Issue #721: the new-day editor pre-filled its name from the day
count (size + 1). After removing an empty middle day from
第 1/2/3 天, the next new day was pre-filled 第 3 天 again, so two
different days shared one switcher label. The editor must take the
model's collision-free default name instead.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryDaysActivity.java').read_text(encoding='utf-8')


class DaysDefaultNameUnique(unittest.TestCase):
    def test_new_day_editor_uses_collision_free_default(self):
        editor = re.search(r'private void editDay\(int index,.*?'
                           r'\n    private ', ACTIVITY, re.S)
        self.assertIsNotNone(editor, 'editDay not found')
        self.assertIn('draft.defaultName()', editor.group(0),
                      'new-day default must avoid existing day names')
        self.assertNotIn('draft.days.size() + 1', editor.group(0),
                         'count+1 collides after a middle day is removed')


if __name__ == '__main__':
    unittest.main()
