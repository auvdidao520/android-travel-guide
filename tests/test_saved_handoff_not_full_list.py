"""Issue #812: with many saved places, opening the map list or the
notebook carried every saved place's name/id/label in the launch
extras (and the notebook re-carried them in saved state), which can
exceed the Binder transaction buffer before the target page starts.
Both entries must hand over only a small selector; the target page
reads the same saved set itself.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
def read(rel):
    return (ROOT / rel).read_text(encoding='utf-8')

PLACES = read('app/src/main/java/com/example/travelguide/places/'
              'PlacesActivity.java')
MAP = read('app/src/main/java/com/example/travelguide/places/'
           'PlacesMapActivity.java')
PROFILE = read('app/src/main/java/com/example/travelguide/'
               'DeviceProfileActivity.java')
NOTES = read('app/src/main/java/com/example/travelguide/notes/'
             'TravelNotesActivity.java')


class SavedHandoffNotFullList(unittest.TestCase):
    def test_saved_map_list_hands_over_account_only(self):
        self.assertIn('savedListIntent', MAP)
        self.assertIn('savedListIntent(this, accountId)', PLACES)
        show = re.search(r'private void showMap\b.*?\n    }', PLACES, re.S)
        self.assertIsNotNone(show)
        self.assertIn('saved', show.group(0))

    def test_notebook_entry_carries_no_pin_lists(self):
        self.assertNotIn('withSavedPins(notes, SavedPlaceLinks.forNotebook',
                         PROFILE)
        self.assertNotIn('EXTRA_PIN_IDS', NOTES)
        self.assertNotIn('knownPinIds', NOTES,
                         'saved state must not re-carry every candidate')
        self.assertIn('loadSavedPins', NOTES,
                      'notebook reads candidates itself')


if __name__ == '__main__':
    unittest.main()
