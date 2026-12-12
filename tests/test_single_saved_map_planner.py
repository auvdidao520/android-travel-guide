"""Issue #331: a single saved place's map must offer a way to add the
other stops instead of an AI-itinerary button that always ends at the
three-stop notice. The map page supplements its own point(s) with the
saved places (deduped, current place pre-checked) before opening the
picker; only a genuinely short saved list reaches the notice."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesMapActivity.java').read_text(encoding='utf-8')
LINKS = (ROOT / 'app/src/main/java/com/example/travelguide/places/SavedPlaceLinks.java').read_text(encoding='utf-8')

class SingleSavedMapPlanner(unittest.TestCase):
    def test_map_supplements_with_saved_places(self):
        self.assertIn('openPlanner', MAP)
        self.assertIn('SavedPlaceLinks.savedWithCoordinates', MAP)
        self.assertIn('savedWithCoordinates', LINKS)
    def test_current_place_prechecked_and_read_failure_named(self):
        self.assertIn('pickerSelection.add', MAP)
        self.assertIn('无法读取收藏', MAP)

if __name__ == '__main__':
    unittest.main()
