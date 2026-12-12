"""Issue #638: the history map found a walking road but the base
map could not create the polyline (addPolyline returned null).
The status correctly said the road was found but not drawn, yet
tapping it did not redraw from the geometry already in hand --
only a missing stop (#604) armed the redraw debt.

A found-but-undrawn road must join the same draw recovery as a
missing stop (status tap / resume redraw, no new road query),
and the status must offer that redraw. No road found at all is
not redraw debt. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteMap.java').read_text(encoding='utf-8')
ROADS = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'ItineraryRoads.java').read_text(encoding='utf-8')


class HistoryRouteMapUndrawnRoad(unittest.TestCase):
    def test_undrawn_road_arms_draw_recovery(self):
        draw = re.search(r'private void draw\(boolean fit\) \{.*?\n    \}\n',
                         MAP, re.S).group(0)
        success = draw[:draw.index('} catch')]
        self.assertIn('drawnLegs < visible.size()', success)
        self.assertRegex(success, r'drawFailed = .*drawnLegs < visible\.size\(\)')

    def test_status_offers_redraw_for_undrawn_road(self):
        self.assertIn('段未能画到地图上，点此重绘。', ROADS)
        # Nothing found is not redraw debt: no offer there.
        self.assertIn('"未绘制" + transport + "路线，地图只显示站点。"', ROADS)

    def test_status_tap_redraws_without_new_query(self):
        self.assertIn('roadStatus.setOnClickListener', MAP)
        tap = MAP[MAP.index('roadStatus.setOnClickListener'):]
        self.assertIn('drawFailed', tap[:300])


if __name__ == '__main__':
    unittest.main()
