"""Issue #723: tapping a recent search re-ran the keyword under the
current city/category instead of the search that was actually made.
History must keep city + category + keyword, show them on the entry,
and restore all three before searching; a legacy keyword-only entry
may only fill the keyword box, never fire a search under whatever
conditions happen to be selected."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')
HISTORY_PATH = ROOT / 'app/src/main/java/com/example/travelguide/places/SearchHistory.java'


class RecentSearchRestore(unittest.TestCase):
    def test_history_model_keeps_full_search(self):
        self.assertTrue(HISTORY_PATH.exists(),
                        'SearchHistory model must exist')
        model = HISTORY_PATH.read_text(encoding='utf-8')
        for field in ('city', 'category', 'keyword'):
            self.assertIn(field, model)

    def test_record_keeps_city_and_category(self):
        body = re.search(r'private void runSearch\(.*?\n    }', PLACES, re.S).group(0)
        self.assertIn('recordSearch(wantedCity, words, wantedCategory)', body)

    def test_tap_restores_city_category_keyword_then_searches(self):
        self.assertIn('city.setText(entry.city)', PLACES)
        self.assertIn('keyword.setText(entry.keyword)', PLACES)
        self.assertIn('category = PoiSearch.Category.valueOf(entry.category)', PLACES)
        # The old recent-search tap handler replaced only the keyword
        # and searched under the current city/category. (The hot-word
        # chips above it are keyword suggestions and keep that shape.)
        recent = PLACES[PLACES.index('最近搜索'):]
        self.assertNotIn(
            'suggestionChip(word, () -> { keyword.setText(word); search(); })',
            recent)

    def test_legacy_entry_only_fills_keyword(self):
        self.assertIn('entry.complete()', PLACES)
        legacy = re.search(r'旧记录只有关键词', PLACES)
        self.assertIsNotNone(legacy,
                             'legacy entry must explain it only fills the keyword')


if __name__ == '__main__':
    unittest.main()
