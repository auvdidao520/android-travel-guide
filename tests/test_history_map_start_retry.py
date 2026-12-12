"""Host regression for issue #461: a transient Amap SDK init failure
released the map view, resume() returned on mapView == null, and
re-rendering the same route short-circuited in show(), so the page
never retried until the user left and reopened the trip. Returning
to the page (resume) or re-rendering the same route must re-attempt
startMap() when no map view exists; startMap re-checks key/ABI/
consent itself, and edits below the map are untouched.
Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteMap.java').read_text(encoding='utf-8')


def body(pattern):
    return re.search(pattern, MAP, re.S).group(0)


class HistoryMapStartRetry(unittest.TestCase):
    def test_resume_retries_failed_start(self):
        resume = body(r'void resume\(\) \{.*?\n    }')
        self.assertNotIn('if (mapView == null) return;', resume,
                         'resume must not give up on a failed map start')
        self.assertIn('startMap()', resume,
                      'resume must re-attempt map initialisation')

    def test_same_route_show_retries_failed_start(self):
        show = body(r'void show\(ItineraryRoute next.*?\n    }')
        self.assertRegex(show, r'(?s)route == next.*?mapView != null\) return;',
                         'same-route short-circuit must not skip a '
                         'map that never started')


if __name__ == '__main__':
    unittest.main()
