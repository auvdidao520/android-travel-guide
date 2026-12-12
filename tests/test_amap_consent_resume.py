"""Issue #268: consent granted on another page never reached the
already-built travel panel; resumeMap() returned on mapView == null and
the panel kept asking to enable Amap again.

On resume, a panel with no map yet must start the map when the shared
consent flag is now granted (startMap itself re-checks key/ABI/consent,
so an unconsented panel stays on the enable prompt).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/TravelMapPanel.java').read_text(encoding='utf-8')


class AmapConsentResume(unittest.TestCase):
    def test_resume_starts_map_after_consent_elsewhere(self):
        body = re.search(r'public void resumeMap\(\) \{.*?\n    }', PANEL, re.S).group(0)
        self.assertIn('if (mapView == null) {', body)
        self.assertIn('AmapGate.hasConsent(host)', body)
        self.assertIn('startMap(null);', body)
        self.assertNotIn('if (mapView == null) return;', body)


if __name__ == '__main__':
    unittest.main()
