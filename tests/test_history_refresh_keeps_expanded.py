"""Issue #806: tapping load-older, leaving and returning before the
page landed let the return refresh (queued with the old 60-row
boundary) render after the appended page and shrink the list back
to 60. A refresh whose result no longer contains the oldest shown
trip must re-read from the expanded boundary instead of rendering
the shrunken list.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class HistoryRefreshKeepsExpanded(unittest.TestCase):
    def test_stale_boundary_refresh_rereads_expanded(self):
        self.assertIn('refresh(boolean expandedRetry)', HISTORY)
        refresh = re.search(r'private void refresh\(boolean expandedRetry\)'
                            r'.*?\n    /\*\*\n     \* Replaces the list',
                            HISTORY, re.S).group(0)
        self.assertIn('expandedRetry', refresh)
        self.assertIn('refresh(true)', refresh,
                      'shrunken result must trigger an expanded re-read')


if __name__ == '__main__':
    unittest.main()
