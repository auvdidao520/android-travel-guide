"""Issue #454: a place whose first Amap photo 404s showed
「照片暂不可用」 even when the search data carried a second compliant
photo -- PoiSearch kept only the first URL and the detail tried only
that one. All compliant candidates must travel with the place
(including through saved JSON) and the detail must try them in order
under the same source/timeout/size limits, saying unavailable only
after every candidate fails. Source wiring check; candidate
filtering is host-tested in PlacePhotoOutcomeHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = ROOT / 'app/src/main/java/com/example/travelguide/places/'
POI = (PLACES / 'PoiSearch.java').read_text(encoding='utf-8')
PLACE = (PLACES / 'Place.java').read_text(encoding='utf-8')
ACTIVITY = (PLACES / 'PlacesActivity.java').read_text(encoding='utf-8')


class PhotoFallback(unittest.TestCase):
    def test_search_keeps_all_compliant_candidates(self):
        self.assertIn('photoUrls', POI,
                      'search keeps the candidate list, not one URL (#454)')
        self.assertIn('PlacePhotoOutcome.candidates', POI,
                      'candidates pass the same source filter')

    def test_place_carries_candidates_through_saved_json(self):
        self.assertIn('List<String> photos', PLACE)
        self.assertIn('"photos"', PLACE,
                      'saved places keep fallback candidates')
        self.assertIn('optJSONArray("photos")', PLACE,
                      'old saved rows without candidates still load')

    def test_detail_tries_candidates_in_order(self):
        load = ACTIVITY[ACTIVITY.index('private Future<?> loadPhoto('):]
        load = load[:load.index('\n    private void showMap(')]
        self.assertIn('for (String candidate : place.photos)', load,
                      'detail tries each candidate in order (#454)')
        self.assertIn('isInterrupted()', load,
                      'closing the detail stops further candidates')
        self.assertIn('照片暂不可用', load,
                      'unavailable only after every candidate fails')


if __name__ == '__main__':
    unittest.main()
