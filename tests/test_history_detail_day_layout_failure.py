"""Issue #705: history detail already showed two day groups; on
refresh the trip body and base record read fine but only the day
layout read failed transiently. The groups were cleared to the raw
stop chain and no in-page retry was offered, because a found entry
counted as FRESH and the retry button only renders for stale.

A layout-only failure retains the old groups only for the same exact
stored route version (#705/#848). If the route changed, the freshly
read order replaces the old grouping and the retry is still offered.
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
        compare = 'entry.routeJson.equals(lastEntry.routeJson)'
        self.assertIn(compare, load, 'layout fallback is tied to the saved route version')
        self.assertLess(load.index(compare), load.index('lastEntry = entry;'))
        self.assertRegex(load, r'if \(!layoutFailed \|\| !sameRoute\) \{[^}]*dayLabels =',
                         'only same-version groups survive a layout-only failure')

    def test_layout_failure_offers_retry(self):
        render = DETAIL[DETAIL.index('private void render('
                                      'DeviceItineraryStore.Entry entry,'
                                      ' HistoryDetail.LoadState state,'):]
        self.assertIn('dayLayoutStale', render,
                      'render must surface the layout failure (#705)')
        self.assertIn('重新读取', render)


if __name__ == '__main__':
    unittest.main()
