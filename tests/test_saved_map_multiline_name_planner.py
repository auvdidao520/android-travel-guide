"""Issue #472: an old saved place whose stored name spans two lines
is plannable from the saved list (Place.routeStop normalizes it,
#219), but opening that place's map and tapping AI 行程 dropped it:
the map rebuilt the Stop from the raw multi-line name, which
ItineraryRoute.Stop rejects, and the supplement loop then skipped
the place by id. Both entries must accept the same normalized stop,
keeping the original id and coordinates."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACE = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         / 'Place.java').read_text(encoding='utf-8')
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/places'
       / 'PlacesMapActivity.java').read_text(encoding='utf-8')


class SavedMapMultilineNamePlanner(unittest.TestCase):
    def test_normalization_is_shared_not_copied(self):
        # One normalization, used by the saved-list path...
        self.assertIn('static String routeName(', PLACE)
        route_stop = re.search(r'ItineraryRoute\.Stop routeStop\(\) \{.*?\n    }',
                               PLACE, re.S).group(0)
        self.assertIn('routeName(name)', route_stop)
        # ...and by the map page rebuilding its own candidates.
        candidates = re.search(
            r'private ArrayList<ItineraryRoute\.Stop> routeCandidates\(\) \{.*?\n    }',
            MAP, re.S).group(0)
        self.assertIn('Place.routeName(names.get(i))', candidates)
        self.assertNotIn('new ItineraryRoute.Stop(ids.get(i), names.get(i)',
                         candidates)


if __name__ == '__main__':
    unittest.main()
