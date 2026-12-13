"""Issue #705: history detail already showed two day groups; on
refresh the trip body and base record read fine but only the day
layout read failed transiently. The groups were cleared to the raw
stop chain and no in-page retry was offered, because a found entry
counted as FRESH and the retry button only renders for stale.

A layout-only failure must keep the shown groups, mark them as the
last read, and offer the in-page retry -- also when there are no
old groups yet. Only a successful layout read (or a confirmed
unscheduled trip) replaces the groups.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DETAIL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
          '/ItineraryDetailActivity.java').read_text(encoding='utf-8')


class HistoryDetailDayLayoutFailure(unittest.TestCase):
    def test_layout_failure_is_tracked_not_cleared(self):
        self.assertIn('dayLayoutStale', DETAIL,
                      'layout-only failure needs its own state (#705)')
        load = re.search(r'private void loadDeviceTrip\(\) \{.*?\n    }',
                         DETAIL, re.S).group(0)
        self.assertIn('dayLayoutFailed', load)
        # The fresh-entry branch must not overwrite shown groups
        # with the empty lists from a failed layout read.
        self.assertRegex(load, r'if \(!layoutFailed\) \{[^}]*dayLabels =',
                         'shown groups survive a layout-only failure')

    def test_layout_failure_offers_retry(self):
        render = DETAIL[DETAIL.index('private void render('
                                      'DeviceItineraryStore.Entry entry,'
                                      ' HistoryDetail.LoadState state,'):]
        self.assertIn('dayLayoutStale', render,
                      'render must surface the layout failure (#705)')
        self.assertIn('重新读取', render)


if __name__ == '__main__':
    unittest.main()
