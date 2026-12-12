"""Issue #267: 「我的」打开无路线旧行程只跳总列表，丢掉选中记录。

The direct action must open the selected record's detail page (which
renders route-less text trips), carrying that entry, not launch the
history list without the selection.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/DeviceProfileActivity.java').read_text(encoding='utf-8')


class ProfileHistoryDirect(unittest.TestCase):
    def test_route_less_direct_opens_selected_detail(self):
        block = re.search(r'historyDirect\.put\(.*?\}\)\);', PROFILE, re.S).group(0)
        self.assertIn('ItineraryDetailActivity.open(this, selected, false, false)', block)
        self.assertNotIn('open(ItineraryHistoryActivity.class, null)', block)


if __name__ == '__main__':
    unittest.main()
