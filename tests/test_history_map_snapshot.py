"""Host regression guard for issue #458.

Opening a day-scheduled history map read visit progress first and
the day layout second, in separate SELECTs. A concurrent write
between them (marking the first stop visited, then reordering the
rest) spliced the new day order with the old progress, so the
next-stop bar pointed back at a stop already marked visited.

Route, day order and visit marks must come from the one-statement
snapshot (ItineraryDayStore.loadSnapshot, as export already does
for #234/#349). If a consistent snapshot cannot be read, progress
stays unknown (read = null, no next stop) while the layout alone
may still be shown for its labels (#473/#224).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ROUTE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryRouteActivity.java').read_text(encoding='utf-8')


class HistoryMapSnapshot(unittest.TestCase):
    def load_body(self):
        match = re.search(r'private void load\(Bundle state\).*?DeviceItineraryStore\.Entry result = found;',
                          ROUTE, re.S)
        self.assertIsNotNone(match, 'load() not found')
        return match.group(0)

    def test_order_and_progress_come_from_one_snapshot(self):
        body = self.load_body()
        self.assertIn('ItineraryDayStore.loadSnapshot(store, id)', body)
        # Progress and order are taken from that same snapshot state.
        self.assertIn('.visited', body)
        self.assertIn('.days.orderedStops(', body)
        # No separate visits read and no bare multi-SELECT load()
        # splicing a different committed version into the map.
        self.assertNotIn('store.visits(id)', body)
        self.assertNotIn('ItineraryDayStore.load(store, id)', body)

    def test_unreadable_snapshot_offers_no_next_stop(self):
        body = self.load_body()
        # The fallback keeps progress unknown rather than judging
        # stale marks against a newer order.
        self.assertIn('read = null;', body)


if __name__ == '__main__':
    unittest.main()
