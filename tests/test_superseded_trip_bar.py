"""Issue #326: a new plan request clear()ed the retained trip and
resumeMap() removed the old overlays, but the next-stop bar still
showed the old place with a navigation button that did nothing
(trip == null). The superseded branch must re-render the bar (which
hides it when there is no current trip) and collapse it.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         '/TravelMapPanel.java').read_text(encoding='utf-8')


class SupersededTripBar(unittest.TestCase):
    def test_resume_clears_bar_with_overlays(self):
        body = re.search(
            r'if \(com\.example\.travelguide\.itinerary\.TripMapPreview'
            r'\.superseded\(trip\)\) \{(.*?)\n        }', PANEL, re.S).group(1)
        self.assertIn('trip = null;', body)
        self.assertIn('removeTripOverlays();', body)
        self.assertIn('renderTripBar();', body)
        self.assertIn('tripBarExpanded = false;', body)


if __name__ == '__main__':
    unittest.main()
