"""Host regression for issue #714: in loadOlder the remainder count
(countOlderThan) ran before the day-layout read inside the same
try, so a count failure jumped to the outer catch and the older
trips already read were appended without their layouts -- their
cards said 「分天状态未知」 although layout and visits were
readable. The count must fail alone (remainder unknown, -1, as in
refresh #449) and the page must already hold its matching layouts before counting. Source-contract check, mirroring
test_history_count_failure_keeps_list.py; not a runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def load_older():
    start = ACTIVITY.index('private void loadOlder(')
    nxt = ACTIVITY.find('\n    private ', start + 1)
    return ACTIVITY[start:nxt if nxt != -1 else len(ACTIVITY)]


class LoadOlderCountFailureLayouts(unittest.TestCase):
    def test_guest_count_failure_is_isolated_from_snapshot_read(self):
        load = load_older()
        self.assertRegex(
            load,
            r'try\s*\{\s*olderRemaining = page\.isEmpty\(\) \? 0\s*'
            r': store\.countOlderThan\([^;]+;\s*\}\s*'
            r'catch \(RuntimeException \w+\) \{\s*olderRemaining = -1;',
            'count failure must mark only the remainder unknown (#714)')
        # The appended page and its layouts are acquired together before counting.
        count_at = load.index('countOlderThan')
        layouts_at = load.index('page = store.listHistoryBefore(cursor);')
        self.assertLess(layouts_at, count_at)


if __name__ == '__main__':
    unittest.main()
