"""Issue #332: a keyword rejected by local validation (empty city,
no key, no consent) was still written to recent searches before any
request was sent. History must be recorded only after every local
check passes and the search is actually submitted."""
from pathlib import Path
import re
import unittest
ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')

class SearchHistoryValidation(unittest.TestCase):
    def test_history_recorded_after_validation_before_submit(self):
        body = re.search(r'private void runSearch\(.*?\n    }', PLACES, re.S).group(0)
        record = body.index('recordSearch(wantedCity, words, wantedCategory)')
        self.assertGreater(record, body.index('wantedCity.isEmpty()'))
        self.assertGreater(record, body.index('sdkConsent()'))
        self.assertGreater(record, body.index('hasConfiguredKey'))
        self.assertLess(record, body.index('submitSearch'))

    def test_search_navigation_cannot_submit_current_form(self):
        # #854: both ways out of saved marks are navigation, not submit.
        self.assertIn('action("地点搜索", this::showSearch)', PLACES)
        self.assertIn('"去搜索地点", v -> showSearch()', PLACES)
        self.assertIn('action("搜索当前分类", this::search)', PLACES)
        body = re.search(r'private void showSearch\(\) \{.*?\n    }', PLACES, re.S).group(0)
        self.assertIn('searchCommitted(false)', body)
        self.assertIn('render(previous.places(), previous.title(), newRevision())', body)
        self.assertNotRegex(body, r'getText\(|recordSearch\(|\bsearch\(')

    def test_consent_dispatch_records_but_restore_and_retry_do_not(self):
        # Issue #429: the first search actually sent after the user
        # taps 同意并搜索 was dispatched through the no-record
        # restore entry, so it never entered recent searches. The
        # consent dispatch is that query's first real submission and
        # must record once; recreation restore and failure retry of
        # an already-dispatched query must not record again.
        consent = re.search(
            r'setPositiveButton\("同意并搜索", \(d, w\) -> \{(.*?)\}\)',
            PLACES, re.S)
        self.assertIsNotNone(consent)
        self.assertIn('searchCommitted(true)', consent.group(1))
        self.assertIn('else if (state != null) searchCommitted(false);', PLACES)
        self.assertIn('"重试搜索", v -> searchCommitted(false)', PLACES)
        committed = re.search(
            r'private void searchCommitted\(boolean recordHistory\) \{.*?\n    }',
            PLACES, re.S)
        self.assertIsNotNone(committed,
            'searchCommitted must take the record-history decision')
        self.assertIn('category, recordHistory)', committed.group(0))

if __name__ == '__main__':
    unittest.main()
