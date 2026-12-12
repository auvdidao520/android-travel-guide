"""Host regression for issue #432: the last older trip was appended by
loadOlder, then countOlderThan failed, and the footer still claimed
「还有 1 份」 from the pre-append count. A count that could not be read
after a successful append must become unknown (-1, the existing
sentinel), never the stale number; the footer then offers a retry
without a number, and a later successful zero removes it.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def method(pattern):
    match = re.search(pattern, ACTIVITY, re.S)
    assert match, pattern
    return match.group(0)


class OlderCountUnknown(unittest.TestCase):
    def test_append_then_count_failure_drops_stale_count(self):
        load = method(r'private void loadOlder\(\).*?\n    private Button action')
        self.assertIn('int olderRemaining = -1;', load,
                      'remaining starts unknown until the count is read')
        self.assertNotIn('olderAtStart', load,
                         'the pre-append count must not survive a failed recount')
        self.assertIn('countOlderThan', load)
        self.assertIn('countItinerariesBefore', load,
                      'legacy paging has the same append-then-count shape')

    def test_unknown_count_offers_retry_without_a_number(self):
        self.assertIn('更早行程数量未知', ACTIVITY)
        footer = method(r'if \(older > 0.*?TravelUi\.enterStagger\(list\);')
        self.assertIn('older < 0', footer,
                      'unknown count still offers the load-older retry')
        self.assertIn('refresh()', footer,
                      'retry recounts the expanded interval')


if __name__ == '__main__':
    unittest.main()
