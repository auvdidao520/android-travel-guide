"""Issue #604: history route map draws the walking line but the SDK
returns null for the second stop's marker. The page still said
「已绘制 1 / 1 段高德步行路线」 with drawFailed=false, so the missing
numbered stop looked deleted and no redraw was owed.

Roads and stops must be checked separately: keep what drew, report
how many stops are missing, and fold the miss into the existing
draw-recovery (drawFailed retry on resume, plus tapping the status
to redraw) without touching the saved route or visit state.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryRouteMap.java').read_text(encoding='utf-8')


def draw_body():
    return re.search(r'private void draw\(boolean fit\) \{.*?\n    \}\n', MAP, re.S).group(0)


class HistoryRouteMapMissingStop(unittest.TestCase):
    def test_marker_result_counted(self):
        body = draw_body()
        self.assertIn('map.addMarker(', body)
        self.assertIn('!= null', body[body.index('map.addMarker('):])
        self.assertIn('missingStops', body)

    def test_missing_stop_reported_and_keeps_drawn_map(self):
        body = draw_body()
        # Status carries the missing count alongside the road count.
        self.assertIn('missingStops)', body)
        # Partial draw stays visible: only the exception path hides.
        success = body[:body.index('} catch')]
        self.assertIn('mapView.setVisibility(View.VISIBLE);', success)
        self.assertNotIn('View.INVISIBLE', success)

    def test_missing_stop_joins_draw_recovery(self):
        body = draw_body()
        success = body[:body.index('} catch')]
        # Not a complete success: the redraw debt stays armed with
        # this draw's fit intent, so resume retries once (#430).
        self.assertIn('drawFailed = missingStops > 0 || drawnLegs < visible.size();', success)
        self.assertIn('failedFit = fit;', success)
        resume = re.search(r'void resume\(\) \{.*?\n    \}\n', MAP, re.S).group(0)
        self.assertIn('draw(failedFit && !userMovedCamera)', resume)

    def test_status_tap_redraws(self):
        self.assertIn('roadStatus.setOnClickListener', MAP)


if __name__ == '__main__':
    unittest.main()
