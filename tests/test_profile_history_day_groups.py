"""Issue #805: expanding a day-scheduled trip on the profile page
still labelled the original stop order as the current route, because
the profile snapshot read never loaded the day layout. The preview
must group stops by the saved days (original plan labelled as such),
and an unreadable layout must not call the original order current.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PREVIEW = (ROOT / 'app/src/main/java/com/example/travelguide/'
           'ProfilePreview.java').read_text(encoding='utf-8')
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/'
           'DeviceProfileActivity.java').read_text(encoding='utf-8')
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'DeviceItineraryStore.java').read_text(encoding='utf-8')


class ProfileHistoryDayGroups(unittest.TestCase):
    def test_snapshot_reads_day_layout(self):
        snapshot = re.search(r'public Snapshot snapshot\(int limit\).*?'
                             r'\n    /\*\* Exact number',
                             STORE, re.S).group(0)
        self.assertIn('layout_json', snapshot)
        self.assertIn('dayStopNames()', STORE)
        self.assertIn('dayLabels()', STORE)

    def test_preview_groups_by_day_and_labels_original(self):
        self.assertIn('当前分天安排', PREVIEW)
        self.assertIn('原始安排', PREVIEW)
        self.assertIn('entry.dayLabels()', PROFILE)
        self.assertIn('entry.dayStopNames()', PROFILE)


if __name__ == '__main__':
    unittest.main()
