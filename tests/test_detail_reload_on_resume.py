"""Issue #325: editing a stop on the map page and returning to the
same detail page kept showing the pre-edit stops, because the detail
only read the record in onCreate. Returning (onResume, after the
first resume that follows onCreate) must re-read the current record;
legacy text records carried in the Intent have nothing to re-read.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DETAIL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
          '/ItineraryDetailActivity.java').read_text(encoding='utf-8')


class DetailReloadOnResume(unittest.TestCase):
    def test_resume_rereads_device_trip(self):
        body = re.search(r'protected void onResume\(\) \{.*?\n    }',
                         DETAIL, re.S).group(0)
        self.assertIn('loadDeviceTrip()', body)
        # Only device trips (id > 0) re-read; the first resume right
        # after onCreate must not double-load.
        self.assertIn('id > 0', body)
        self.assertIn('resumedOnce', body)


if __name__ == '__main__':
    unittest.main()
