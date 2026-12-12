"""Issue #563: chooseFrom called ItineraryRoute.ordered() once per
candidate, rebuilding the full index each time on the UI thread.
The picker must build the plannable set in one pass instead."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryActivity.java').read_text(encoding='utf-8')


class PickerCandidateIndex(unittest.TestCase):
    def test_choose_from_indexes_once(self):
        body = re.search(r'public static void chooseFrom\(.*?\n    // Reuse the existing chat page',
                         ACTIVITY, re.S).group(0)
        self.assertIn('ItineraryRoute.plannableIds(coordinateCandidates)', body)
        self.assertNotIn('ItineraryRoute.ordered(coordinateCandidates', body)


if __name__ == '__main__':
    unittest.main()
