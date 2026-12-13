"""Issue #820: in a low landscape window the places search page gave
the results ScrollView zero height -- hero, search controls, status
and actions consumed the whole window and the weight-1 remainder
was nothing, so results and the retry card were invisible even with
the keyboard closed. In a compact-height window the whole page must
scroll together and the results area must keep a usable height;
tall windows keep the current fixed-chrome layout.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/places'
            '/PlacesActivity.java').read_text(encoding='utf-8')


class PlacesCompactHeightResults(unittest.TestCase):
    def test_compact_height_detected_from_window(self):
        self.assertIn('screenHeightDp', ACTIVITY)
        self.assertIn('compactHeight', ACTIVITY)

    def test_compact_page_scrolls_with_results_height_floor(self):
        self.assertIn('pageScroll', ACTIVITY)
        # Results keep a fixed usable height in compact windows
        # instead of only the (zero) weight remainder.
        self.assertRegex(ACTIVITY, r'compactHeight \? dp\(\d+\) : 0')
        self.assertIn('setContentView(compactHeight ? pageScroll : page)',
                      ACTIVITY)


if __name__ == '__main__':
    unittest.main()
