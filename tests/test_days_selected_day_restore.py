"""Issue #335: the day being viewed in the multi-day editor lived
only in an instance field, so rotation restored the draft but reset
the view to day 1. The selected day must round-trip through
onSaveInstanceState and be clamped by the existing render bounds."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
DAYS = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryDaysActivity.java').read_text(encoding='utf-8')

class DaysSelectedDayRestore(unittest.TestCase):
    def test_selected_day_saved_and_restored(self):
        self.assertIn('STATE_SELECTED_DAY', DAYS)
        self.assertIn('putInt(STATE_SELECTED_DAY, selectedDay)', DAYS)
        self.assertIn('getInt(STATE_SELECTED_DAY', DAYS)

if __name__ == '__main__':
    unittest.main()
