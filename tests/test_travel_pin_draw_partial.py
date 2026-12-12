"""Issue #483: on the travel home map, a saved pin with coordinates
whose marker creation returned null was silently missing: the list
still showed it, the map did not, and the status line kept the
normal long-press/import hint with no retry.

A partial draw is its own state, distinct from a successful draw
and from a pin-read failure (#245): keep the saved list and the
markers that did draw, say how many pins are not drawn, and let
the status line redraw them without touching saved data.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
STATUS = (ROOT / 'app/src/main/java/com/example/travelguide/places'
          '/TravelPinStatus.java').read_text(encoding='utf-8')
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         '/TravelMapPanel.java').read_text(encoding='utf-8')


class TravelPinDrawPartial(unittest.TestCase):
    def test_status_tracks_undrawn_pins_as_retryable(self):
        self.assertIn('void markersDrawn(int drawn, int expected)', STATUS)
        self.assertIn('boolean drawRetryable()', STATUS)
        self.assertIn('没画出来', STATUS)
        self.assertIn('重新绘制', STATUS)

    def test_panel_counts_null_markers_and_offers_redraw(self):
        body = re.search(r'private void renderMarkers\(\) \{.*?\n    \}\n',
                         PANEL, re.S).group(0)
        self.assertIn('markersDrawn(', body)
        self.assertIn('updatePinStatus()', body)
        # Tapping the status line redraws a partial draw in place;
        # only a read failure re-reads the store.
        self.assertIn('drawRetryable()', PANEL)
        self.assertIn('renderMarkers()', PANEL)


if __name__ == '__main__':
    unittest.main()
