"""Issue #794: on the travel map, selecting saved pin B from the list
while B's marker had not drawn yet moved the camera and opened B's
detail but left A as the selected pin; a later redraw then highlighted
A over B. The list selection must record B as selected even when its
marker is missing, so the redraw highlights B.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


class TravelPinSelectedBeforeDrawn(unittest.TestCase):
    def test_focus_selects_even_without_marker(self):
        body = re.search(r'private void focusPin\(Place place\) \{.*?'
                         r'\n    private void openPinExternally',
                         PANEL, re.S).group(0)
        select_at = body.index('selectPin(place.id)')
        marker_at = body.index('markers.get(place.id)')
        self.assertLess(select_at, marker_at,
                        'selection must not wait for a drawn marker')
        self.assertNotIn('if (marker != null) {\n                    selectPin',
                         body)


if __name__ == '__main__':
    unittest.main()
