"""Issue #446: the day editor used the system DatePickerDialog with
its default 2100 cap while the model accepts 1900-2200. The editor
must set the picker's min/max from the model's range."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
DAYS = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryDaysActivity.java').read_text(encoding='utf-8')


class DaysPickerRange(unittest.TestCase):
    def test_picker_bounds_set_from_model(self):
        self.assertIn('setMinDate(', DAYS)
        self.assertIn('ItineraryDays.pickerMinMillis(ZoneId.systemDefault())', DAYS)
        self.assertIn('setMaxDate(', DAYS)
        self.assertIn('ItineraryDays.pickerMaxMillis(ZoneId.systemDefault())', DAYS)


if __name__ == '__main__':
    unittest.main()
