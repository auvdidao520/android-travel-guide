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
        record = body.index('recordSearch(words)')
        self.assertGreater(record, body.index('wantedCity.isEmpty()'))
        self.assertGreater(record, body.index('sdkConsent()'))
        self.assertGreater(record, body.index('hasConfiguredKey'))
        self.assertLess(record, body.index('submitSearch'))

if __name__ == '__main__':
    unittest.main()
