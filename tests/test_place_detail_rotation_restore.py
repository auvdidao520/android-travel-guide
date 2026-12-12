"""Host regression for issue #689: rotating while a place detail
was open (from search results or the saved list) recreated
PlacesActivity with only the list restored -- the open detail
was lost. onSaveInstanceState saved the search/picker state but
not the open place, and onCreate only reloaded the list.

The open place must ride the saved state (Place.json/fromSaved
round-trip) and reopen after recreation; a detail the user
closed must not reopen (dismiss clears it, except the dismiss
caused by the configuration change itself); an unrestorable
place falls back to the list with an explanation, not silence.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
          'PlacesActivity.java').read_text(encoding='utf-8')


def method(signature):
    start = PLACES.index(signature)
    end = PLACES.index('\n    }', start)
    return PLACES[start:end]


class PlaceDetailRotationRestore(unittest.TestCase):
    def test_open_detail_saved_in_state(self):
        save = method('protected void onSaveInstanceState(')
        self.assertIn('STATE_DETAIL_PLACE', save,
                      'open place must be saved for recreation (#689)')
        self.assertIn('openDetail', save)

    def test_detail_reopens_after_recreation(self):
        create = method('public void onCreate(')
        self.assertIn('STATE_DETAIL_PLACE', create,
                      'recreation must read the open place back (#689)')
        self.assertIn('Place.fromSaved(', create)
        self.assertIn('details(', create,
                      'restored place detail must reopen (#689)')

    def test_user_closed_detail_stays_closed(self):
        details = method('private void details(')
        self.assertIn('openDetail = place', details)
        self.assertIn('isChangingConfigurations()', details,
                      'only a user dismiss clears the open detail; '
                      'the rotation dismiss must not (#689)')
        self.assertIn('openDetail = null', details)

    def test_unrestorable_detail_explains_fallback(self):
        create = method('public void onCreate(')
        self.assertIn('地点详情无法恢复', create,
                      'unavailable place falls back to the list '
                      'with an explanation (#689)')


if __name__ == '__main__':
    unittest.main()
