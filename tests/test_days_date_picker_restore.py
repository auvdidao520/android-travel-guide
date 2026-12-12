"""Issue #452: in the day editor's inner calendar, picking a date
without pressing the calendar's confirm and then rotating lost the
tentative selection -- only the outer form (with the old date) was
restored and the calendar stayed closed. The open picker's tentative
date must ride in saved state and reopen on top of the restored form,
without writing it into the day until confirm; cancel keeps the old
date. Source wiring check, mirroring test_days_selected_day_restore.py.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryDaysActivity.java').read_text(encoding='utf-8')


class DatePickerRestore(unittest.TestCase):
    def test_open_picker_tentative_date_is_saved(self):
        self.assertIn('openDatePicker', ACTIVITY,
                      'the showing picker is tracked for saved state')
        save = ACTIVITY[ACTIVITY.index('protected void onSaveInstanceState('):]
        self.assertIn('PICKER_DATE', save,
                      'tentative picker date rides in saved state (#452)')
        self.assertIn('getDatePicker()', save,
                      'saved value is the picker widget current selection')

    def test_restore_reopens_picker_without_applying(self):
        self.assertIn('PICKER_DATE', ACTIVITY)
        load = ACTIVITY[ACTIVITY.index('private void load('):]
        load = load[:load.index('\n    private void render()')]
        self.assertIn('PICKER_DATE', load,
                      'restore reads the tentative picker date')
        edit = ACTIVITY[ACTIVITY.index('private void editDay(int index,'):]
        edit = edit[:edit.index('\n    private void chooseDay(')]
        self.assertIn('showDatePicker(', edit,
                      'picker reopening shares the normal open path')
        # The tentative date must not be written into the outer form
        # on restore: only the picker's confirm callback sets date[0].
        self.assertNotIn('date[0] = pickerDate', edit)
        self.assertNotIn('date[0] = restoredPicker', edit)


if __name__ == '__main__':
    unittest.main()
