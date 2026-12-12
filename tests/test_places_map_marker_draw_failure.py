"""Issue #565: the places-map loaded callback cancelled the timeout
and retry, then drew markers unguarded; one marker throwing left the
status on 「正在加载应用内高德地图」 with no retry. Drawing must be
per-marker guarded, the status must report the shortfall, and a
redraw must be offered while drawn markers stay."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/places'
            / 'PlacesMapActivity.java').read_text(encoding='utf-8')


class PlacesMapMarkerDrawFailure(unittest.TestCase):
    def test_loaded_callback_guards_marker_drawing(self):
        body = re.search(r'map\.setOnMapLoadedListener\(\(\) -> \{.*?\n            \}\);',
                         ACTIVITY, re.S).group(0)
        self.assertIn('drawMarkersOnMap(map)', body)
        self.assertIn('PlacesMapCamera.drawMarkers(names.size()', ACTIVITY)
        self.assertIn('PlacesMapCamera.markerStatus(drawn, names.size())', ACTIVITY)
        self.assertIn('重新绘制标记', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
