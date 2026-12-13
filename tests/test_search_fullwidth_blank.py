"""Issue #717: a city of one full-width space (U+3000) bypassed the
empty-city check and was submitted to Amap as a city (and recorded
in recent searches), and a full-width-space keyword became an
invisible recent-search entry. String.trim() only removes chars
<= U+0020, so ASCII blank took the rejection path while U+3000
did not. Same blank rule as #683: strip() everywhere the search
inputs and history are normalised -- empty city never submits or
records, a blank keyword still allows the by-category search but
adds no history entry, and legacy blank entries never read back.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/places/SearchHistory.java').read_text(encoding='utf-8')


def method(signature):
    start = PLACES.index(signature)
    return PLACES[start:PLACES.index('\n    }', start)]


class SearchFullwidthBlank(unittest.TestCase):
    def test_search_inputs_strip_fullwidth_blank(self):
        search = method('private void search()')
        self.assertIn('city.getText().toString().strip()', search)
        self.assertIn('keyword.getText().toString().strip()', search)
        self.assertNotIn('.trim()', search)

    def test_run_search_normalises_restored_query(self):
        # A committed query restored from saved state can still carry
        # U+3000; runSearch must apply the same rule before the
        # empty-city check and the history record.
        run = method('private void runSearch(')
        self.assertIn('.strip()', run)
        self.assertLess(run.index('.strip()'), run.index('wantedCity.isEmpty()'))
        self.assertLess(run.index('.strip()'),
                        run.index('recordSearch(wantedCity, words, wantedCategory)'))

    def test_history_never_keeps_blank_entries(self):
        # Since #723 history entries are city/category/keyword
        # triples modelled by SearchHistory; the blank rule lives
        # in its clean(): strip() there means a legacy U+3000-only
        # entry parses to nothing and a blank field can never form
        # a complete (recordable) entry.
        read = method('private List<SearchHistory.Entry> readSearchHistory()')
        self.assertIn('SearchHistory.parse(raw)', read)
        record = method('private void recordSearch(')
        self.assertIn('entry.complete()', record)
        self.assertIn('.strip()', HISTORY)
        self.assertNotIn('.trim()', HISTORY)


if __name__ == '__main__':
    unittest.main()
