"""Issue #816: two same-name custom markers (入口/东门, 入口/西门)
were distinguishable in the travel map drawer, but entering planner
place-picking from saved places dropped the note: candidates only
carried the (empty) address, so the picker showed two identical
rows pointing at different IDs/coordinates. Every planner entry
must carry the display-only disambiguation detail (local note, else
address, else coordinates); real name/ID/coordinates are untouched
and the note never joins the planning request.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = ROOT / 'app/src/main/java/com/example/travelguide/places'
ACTIVITY = (PLACES / 'PlacesActivity.java').read_text(encoding='utf-8')
MAP = (PLACES / 'PlacesMapActivity.java').read_text(encoding='utf-8')


class PlannerPinNoteLabel(unittest.TestCase):
    def test_saved_list_entry_carries_note_detail(self):
        self.assertNotIn('addresses.add(place.address)', ACTIVITY)
        self.assertIn('PinLabels.plannerDetail(', ACTIVITY)

    def test_map_entries_carry_note_detail(self):
        self.assertNotIn(': place.address)', MAP)
        self.assertGreaterEqual(MAP.count('PinLabels.plannerDetail('), 2,
                                'map intent labels and the saved-places '
                                'supplement both need the detail')


if __name__ == '__main__':
    unittest.main()
