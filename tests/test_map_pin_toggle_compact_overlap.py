"""Integration wiring for the compact AMap chrome regression (#830 and trip details).

The actual height budget is tested in MapChromeBudgetHostTest. This host
check guards the two UI entry points and that the result is applied before
Android lays out and dispatches touches to either overlapping layer.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         '/TravelMapPanel.java').read_text(encoding='utf-8')


class MapCompactOverlap(unittest.TestCase):
    def test_both_panels_enter_the_same_measurement_pass(self):
        self.assertRegex(PANEL, r'pinSheet\.setVisibility\(open \? View\.VISIBLE : View\.GONE\)')
        self.assertRegex(PANEL, r'tripDetails\.setVisibility\(tripBarExpanded \? View\.VISIBLE : View\.GONE\)')
        self.assertIn('tripDetails = new ScrollView(host)', PANEL)
        self.assertRegex(PANEL, r'adjustCompactChrome\(widthSpec, heightSpec\);\s*super\.onMeasure')

    def test_header_yields_and_restores_without_layout_posts(self):
        self.assertIn('headerHiddenForPanels = false;', PANEL)
        self.assertIn('headerHiddenForPanels = fit.hideHeader;', PANEL)
        self.assertIn('header.setVisibility(headerHiddenForPanels ? View.INVISIBLE : View.VISIBLE)', PANEL)
        self.assertNotIn('post(this::adjustCompactChrome)', PANEL)

    def test_budget_changes_only_the_two_scroll_viewports(self):
        body = re.search(r'private void adjustCompactChrome\(int widthSpec, int heightSpec\) \{(.*?)\n    \}',
                         PANEL, re.S)
        self.assertIsNotNone(body)
        part = body.group(1)
        self.assertIn('dock.measure(dockWidth, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))', part)
        self.assertIn('setMeasuredHeight(pinScroll, fit.pinHeight)', part)
        self.assertIn('setMeasuredHeight(tripDetails, fit.tripHeight)', part)
        self.assertNotIn('.requestLayout(', part)


if __name__ == '__main__':
    unittest.main()
