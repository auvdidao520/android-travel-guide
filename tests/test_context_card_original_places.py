"""Issue #470: editing the draft on the map must not rewrite the
「从地图带入」context card. That card records the places actually sent
with the request; the edited route belongs to the current draft shown
below it, not to the original input."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryActivity.java').read_text(encoding='utf-8')


class ContextCardOriginalPlaces(unittest.TestCase):
    def test_context_title_uses_submitted_places_not_edited_route(self):
        body = re.search(r'private String contextTitle\(\) \{.*?\n    }',
                         ACTIVITY, re.S).group(0)
        # The submitted selection is the original input, whatever the
        # draft later became on the map.
        self.assertIn('places', body)
        self.assertNotIn('plannedRoute', body)


if __name__ == '__main__':
    unittest.main()
