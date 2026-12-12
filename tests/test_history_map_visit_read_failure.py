"""Issue #473: on the history map, a visits read failure alone hid
the day-layout stop labels (1-1, 1-2, 2-1) and same-day road legs,
because the exception jumped past the layout read. Visit progress
may be unknown (no next-stop navigation) while a readable layout
still supplies its labels, distances and road queries; only an
unreadable layout hides those (#224).

Issue #458 superseded the read shape this guard first pinned
(visits read, then layout read, in separate SELECTs): that spliced
a newer day order with older progress. Route, order and marks now
come from one snapshot; when that cannot be read, progress stays
unknown and the layout-only degraded read still supplies labels.
"""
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
        # Order and progress come from the one-statement snapshot,
        # never a separate visits read spliced with the layout.
        self.assertIn('ItineraryDayStore.loadSnapshot(store, id)', load)
        self.assertNotIn('store.visits(id)', load)
        # Snapshot failure leaves progress unknown (no next stop)
        # instead of aborting the whole load...
        self.assertIn('read = null;', load)
        # ...and the layout-only degraded read still runs after it,
        # so day labels and same-day legs survive (#473).
        layout_at = load.index('ItineraryDayStore.loadWithoutVisits(store, id)')
        snapshot_at = load.index('ItineraryDayStore.loadSnapshot(store, id)')
        self.assertGreater(layout_at, snapshot_at)


if __name__ == '__main__':
    unittest.main()
