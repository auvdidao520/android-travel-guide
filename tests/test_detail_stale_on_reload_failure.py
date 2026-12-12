"""Issue #405: a history detail that already loaded fine lost its whole
page when the onResume re-read hit a temporary store failure: the
reload cleared the content to LOADING first, then replaced it with
FAILED. A refresh failure must keep the last readable entry (marked
stale); only a first-load failure shows FAILED, and only a confirmed
missing record clears the page.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DETAIL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
          '/ItineraryDetailActivity.java').read_text(encoding='utf-8')
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
           '/HistoryDetail.java').read_text(encoding='utf-8')


class DetailStaleOnReloadFailure(unittest.TestCase):
    def test_refresh_failure_keeps_last_entry(self):
        # The reload decision is pure and host-tested in HistoryDetail.
        self.assertIn('static Refresh refresh(', HISTORY)
        self.assertIn('HistoryDetail.refresh(', DETAIL)
        # Loading is only shown when nothing readable is on screen yet.
        body = re.search(r'private void loadDeviceTrip\(\) \{.*?\n    }',
                         DETAIL, re.S).group(0)
        self.assertNotRegex(
            body, r'(?m)^        render\(null, HistoryDetail\.LoadState\.LOADING\);')
        self.assertIn('if (lastEntry == null) render(null,', body)


if __name__ == '__main__':
    unittest.main()
