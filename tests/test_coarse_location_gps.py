"""Issue #724: with only approximate (coarse) permission, HomeLocation
skipped the GPS provider entirely, so when GPS was the only enabled
source it reported unavailable without asking the system. Android
fuzzifies results for coarse-only apps, so an enabled GPS source must
be subscribed like any other; the fix must still be labelled
approximate, never precise."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HOME = (ROOT / 'app/src/main/java/com/example/travelguide/places/HomeLocation.java').read_text(encoding='utf-8')


class CoarseLocationGps(unittest.TestCase):
    def test_gps_subscribed_without_precise_permission(self):
        request = re.search(r'void request\(Callback callback\) \{.*?\n    }',
                            HOME, re.S).group(0)
        # Permission (fine or coarse) is still required up front.
        self.assertIn('if (!allowed())', request)
        # GPS subscription must not be gated on precise permission.
        self.assertNotIn('precise() && subscribe(LocationManager.GPS_PROVIDER',
                         request)
        self.assertIn('subscribe(LocationManager.GPS_PROVIDER, next)', request)

    def test_coarse_fix_stays_approximate(self):
        # The exact/precise label still requires fine permission, so a
        # fuzzified coarse result is shown as 我的大致位置.
        self.assertIn('boolean exact = precise() &&', HOME)

    def test_no_source_still_reports_unavailable(self):
        self.assertIn('if (!gps && !network && !fused)', HOME)
        self.assertIn('定位不可用，请检查系统定位或定位权限。', HOME)


if __name__ == '__main__':
    unittest.main()
