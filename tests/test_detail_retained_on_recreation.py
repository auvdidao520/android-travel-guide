"""Issue #484: a history detail that had read fine lost its whole
page on rotation when the recreated page's re-read hit a temporary
store failure. The last readable entry lived only in an Activity
field (#405 protected the same instance), so recreation had
nothing to keep and rendered FAILED.

The last readable entry for the same record must survive
recreation (process-local retention, keyed by record id, like the
pin-import outcome handoff #350): the recreated page shows it,
a failed re-read marks it stale with a retry, a successful re-read
wins, and a confirmed missing record clears it.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DETAIL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
          '/ItineraryDetailActivity.java').read_text(encoding='utf-8')


class DetailRetainedOnRecreation(unittest.TestCase):
    def test_last_entry_is_retained_across_recreation(self):
        self.assertIn('private static DeviceItineraryStore.Entry retainedEntry',
                      DETAIL)
        self.assertIn('private static long retainedId', DETAIL)

    def test_recreated_page_restores_before_rereading(self):
        create = re.search(r'protected void onCreate\(Bundle state\) \{.*?\n    \}\n',
                           DETAIL, re.S).group(0)
        self.assertIn('retainedId == id', create)
        self.assertIn('lastEntry = retainedEntry', create)
        self.assertLess(create.index('lastEntry = retainedEntry'),
                        create.index('loadDeviceTrip()'))

    def test_fresh_read_retains_and_missing_clears(self):
        load = re.search(r'private void loadDeviceTrip\(\) \{.*?\n    \}\n',
                         DETAIL, re.S).group(0)
        self.assertIn('retainedEntry = entry', load)
        self.assertIn('retainedEntry = null', load)


if __name__ == '__main__':
    unittest.main()
