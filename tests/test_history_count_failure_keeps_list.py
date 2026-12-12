"""Issue #449: history trips that already read fine vanished when only
the 「还有多少旧行程」 count failed -- the count shared refresh()'s outer
try, so its exception nulled the whole list. The count must fail alone:
entries stay, the remainder is shown as unknown with a retry, for both
the guest store and the legacy account. Source wiring check, mirroring
test_history_older_count.py; not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def method(name):
    start = ACTIVITY.index(f'private void {name}(')
    nxt = ACTIVITY.find('\n    private ', start + 1)
    return ACTIVITY[start:nxt if nxt != -1 else len(ACTIVITY)]


class CountFailureKeepsList(unittest.TestCase):
    def test_guest_count_failure_is_isolated(self):
        refresh = method('refresh')
        # The count sits in its own try whose failure marks the
        # remainder unknown (-1) instead of clearing `values`.
        self.assertRegex(
            refresh,
            r'try\s*\{\s*older = values\.isEmpty\(\) \? 0\s*'
            r': store\.countOlderThan\([^;]+;\s*\}\s*'
            r'catch \(RuntimeException \w+\) \{\s*older = -1;',
            'guest count failure must not clear the loaded list (#449)')

    def test_legacy_count_failure_is_isolated(self):
        refresh = method('refresh')
        self.assertRegex(
            refresh,
            r'try\s*\{\s*older = values\.isEmpty\(\) \? 0\s*'
            r': account\.countItinerariesBefore\([^;]+;\s*\}\s*'
            r'catch \(RuntimeException \w+\) \{\s*older = -1;',
            'legacy count failure must not clear the loaded list (#449)')

    def test_unknown_remainder_is_shown_with_retry_not_as_empty(self):
        render = ACTIVITY[ACTIVITY.index('private void renderContent('):]
        self.assertIn('更早行程数量未知', render,
                      'unknown remainder is named, not hidden (#449)')
        self.assertRegex(render, r'older < 0',
                         'render distinguishes unknown count from zero')


if __name__ == '__main__':
    unittest.main()
