"""Issue #573: with 61+ history trips loaded (first page plus an older
page), returning to the list and hitting one whole-list read failure
rendered null over `shown`; the retry then derived its boundary from
nothing and re-read only the first 60, dropping the expanded range.
A failed refresh must keep the already-read list (and its oldest
cursor, so the retry re-reads the whole interval), name the failure
with a retry, and must not overwrite the schedule/layout labels.
Source wiring check, mirroring test_history_count_failure_keeps_list.py
(#449); not an Android runtime test.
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


class RefreshFailureKeepsExpanded(unittest.TestCase):
    def test_failed_refresh_keeps_shown_list_and_cursor(self):
        refresh = method('refresh')
        # The failure branch runs before the success assignments, so
        # The schedule now lives on each shown row: shown/shownOlder survive and
        # the retained list is what renders (its oldest entry stays
        # the boundary the retry refresh derives from `shown`).
        self.assertRegex(
            refresh,
            r'(?s)if \(display == null && shown != null && !shown\.isEmpty\(\)\) \{'
            r'.*?refreshFailed = true;'
            r'.*?render\(shown, empty, shownOlder\);'
            r'.*?return;\s*\}'
            r'\s*refreshFailed = false;'
            r'\s*render\(display, empty, displayOlder\);',
            'one read failure must keep the expanded list (#573)')
        self.assertNotIn('shown = null', refresh)

    def test_failure_is_named_with_retry_over_kept_list(self):
        render = method('renderContent')
        self.assertIn('刷新失败，已保留当前列表，点按重试', render,
                      'kept list carries a named retry (#573)')
        self.assertRegex(
            render,
            r'(?s)if \(refreshFailed\) \{.*?setOnClickListener\(v -> refresh\(\)\)',
            'retry re-runs refresh against the retained cursor (#573)')

    def test_first_open_failure_still_shows_error_card(self):
        render = method('renderContent')
        # Nothing loaded yet: null still reaches the error card with
        # its own retry, not an empty retained list.
        self.assertRegex(render, r'(?s)entries == null.*?重试.*?v -> refresh\(\)',
                         'first-open failure keeps the error card (#573)')


if __name__ == '__main__':
    unittest.main()
