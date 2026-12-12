"""Issue #636: returning to history queues a refresh; tapping
「加载更早行程」 on the still-visible old list before that refresh
lands fetched the next page, but the refresh had replaced `shown`
with a new list instance holding the same trips, so the fetched
page was silently dropped on reference inequality alone.

The append must validate the actual paging boundary (the cursor
trip is still the oldest shown), not list identity: same boundary
appends to the refreshed list, a genuinely moved boundary is
reported instead of silently discarding the accepted load.
Source-contract check, like the neighbouring history tests.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def load_older_body():
    return re.search(r'private void loadOlder\(\) \{.*?\n    \}\n',
                     ACTIVITY, re.S).group(0)


class HistoryLoadOlderAfterRefresh(unittest.TestCase):
    def test_no_reference_identity_discard(self):
        self.assertNotIn('shown != shownAtStart', load_older_body(),
                         'a same-content refresh must not void the page')

    def test_boundary_validated_by_cursor(self):
        body = load_older_body()
        self.assertIn('cursor.id', body)
        self.assertIn('cursor.createdAt', body)

    def test_moved_boundary_is_not_silent(self):
        body = load_older_body()
        self.assertIn('notifyUser(', body)


if __name__ == '__main__':
    unittest.main()
