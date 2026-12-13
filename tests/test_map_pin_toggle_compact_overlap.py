"""Issue #830: in a low landscape window, expanding the pin drawer
pushed the dock up until the centre of the visible 收起标记点 button
sat inside the top search controls' touch area, so tapping it
triggered 搜索地点 instead. When the expanded dock would overlap
the header, the header must yield (hidden while pins are open,
restored on close) and the pin list must shrink so the toggle stays
inside the window; tall windows keep both.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         '/TravelMapPanel.java').read_text(encoding='utf-8')


class MapPinToggleCompactOverlap(unittest.TestCase):
    def test_toggle_adjusts_compact_chrome(self):
        body = re.search(r'private void togglePins\(boolean open\) \{(.*?)\n    \}',
                         PANEL, re.S)
        self.assertIsNotNone(body)
        self.assertIn('adjustCompactChrome', body.group(1))

    def test_header_yields_and_restores(self):
        self.assertIn('headerHiddenForPins', PANEL)
        self.assertRegex(PANEL, r'header\.setVisibility\(View\.GONE\)')
        self.assertRegex(PANEL, r'header\.setVisibility\(View\.VISIBLE\)')

    def test_pin_list_shrinks_to_fit(self):
        self.assertIn('pinScroll', PANEL)
        body = re.search(r'private void adjustCompactChrome\(\) \{(.*?)\n    \}',
                         PANEL, re.S)
        self.assertIsNotNone(body, 'compact chrome adjustment must exist')
        self.assertIn('pinScroll', body.group(1))


if __name__ == '__main__':
    unittest.main()
