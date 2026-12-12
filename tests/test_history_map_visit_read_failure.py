"""Issue #473: on the history map, a visits read failure alone hid
the day-layout stop labels (1-1, 1-2, 2-1) and same-day road legs,
because the exception jumped past the layout read. Visit progress
may be unknown (no next-stop navigation) while a readable layout
still supplies its labels, distances and road queries; only an
unreadable layout hides those (#224)."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class HistoryMapVisitReadFailure(unittest.TestCase):
    def test_visits_failure_does_not_skip_layout_read(self):
        load = re.search(r'private void load\(Bundle state\) \{.*?\n    private void render',
                         ACTIVITY, re.S).group(0)
        # The visits read is isolated: its failure leaves progress
        # unknown instead of aborting the whole load.
        visits = re.search(
            r'try \{\s*read = store\.visits\(id\);\s*\} catch \(RuntimeException \w+\) \{',
            load)
        self.assertIsNotNone(visits, 'visits read must have its own catch')
        # The layout read still runs after that failure.
        layout_at = load.index('ItineraryDayStore.load(store, id)')
        self.assertGreater(layout_at, visits.end())


if __name__ == '__main__':
    unittest.main()
