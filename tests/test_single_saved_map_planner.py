"""Issue #331: a single saved place's map must offer a way to add the
other stops instead of an AI-itinerary button that always ends at the
three-stop notice. The map page supplements its own point(s) with the
saved places (deduped, current place pre-checked) before opening the
picker; only a genuinely short saved list reaches the notice."""
from pathlib import Path
import re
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

    def test_preselect_only_without_unsubmitted_selection(self):
        # Issue #428: first open pre-checks this map's place, but
        # after the user unchecked it and checked others, rotation
        # restored that selection and reopening re-added the
        # unchecked place. Pre-checking must be gated on there being
        # no unsubmitted selection yet (empty = first open, or a
        # cancel that cleared it per #401).
        # #475 made the open resumable after recreation, so the
        # entry no longer takes the trigger button as a parameter.
        body = MAP[MAP.index('private void openPlanner()'):]
        gate = body.find('pickerSelection.isEmpty()')
        add = body.find('pickerSelection.add')
        self.assertNotEqual(gate, -1,
            'pre-check must check for an existing unsubmitted selection')
        self.assertLess(gate, add,
            'the empty-selection gate must guard the pre-check add')

if __name__ == '__main__':
    unittest.main()
