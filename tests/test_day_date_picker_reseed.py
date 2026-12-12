"""Host regression for issue #688: reopening the day date picker
on a saved 2150-06-17 showed the header at 2150 but the calendar
grid clamped to 2100-12-31. The dialog is constructed with the
initial date while the system picker's default max (2100) still
applies, so the grid's internal selection is clamped first;
widening min/max to the model's 1900-2200 range (#446) afterwards
does not resync the grid.

After widening the range, the picker must be re-seeded with the
initial date (updateDate) before showing, so header, visible
month and highlighted day agree. Source-contract check; the
clamping itself is Android framework behaviour replayed in the
issue, not re-run here.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryDaysActivity.java').read_text(encoding='utf-8')


def method(name):
    start = ACTIVITY.index(f'void {name}(')
    end = ACTIVITY.index('\n    }', start)
    return ACTIVITY[start:end]


class DayDatePickerReseed(unittest.TestCase):
    def test_reseed_after_widening_range_before_show(self):
        show = method('showDatePicker')
        widen = show.index('setMaxDate(')
        self.assertIn('updateDate(', show,
                      'picker is never re-seeded after widening '
                      'the range (#688)')
        reseed = show.index('updateDate(')
        self.assertLess(widen, reseed,
                        'initial date must be re-applied after the '
                        'range widens past the system 2100 cap, or '
                        'the grid keeps the clamped day (#688)')
        self.assertLess(reseed, show.index('picker.show()'))
        reseed_call = show[reseed:show.index(';', reseed)]
        self.assertIn('initial.getYear()', reseed_call)
        self.assertIn('initial.getMonthValue() - 1', reseed_call)
        self.assertIn('initial.getDayOfMonth()', reseed_call)

    def test_range_still_matches_model(self):
        show = method('showDatePicker')
        self.assertIn('pickerMinMillis', show)
        self.assertIn('pickerMaxMillis', show)


if __name__ == '__main__':
    unittest.main()
